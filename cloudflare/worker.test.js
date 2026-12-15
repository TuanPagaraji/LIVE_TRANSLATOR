import test from "node:test";
import assert from "node:assert/strict";
import worker from "./worker.js";

const TOKEN = "test-secret-token";

function mockEnv(options = {}) {
    const calls = [];

    const env = {
        APP_TOKEN: TOKEN,
        AI: {
            async run(model, input) {
                calls.push({ model, input });

                if (options.aiError) {
                    throw new Error("Mock AI failure");
                }

                if (model.includes("whisper")) {
                    return options.whisperResult ?? {
                        text: "Hello world",
                        transcription_info: {
                            language: "english",
                            language_probability: 0.99
                        },
                        segments: [],
                        vtt: ""
                    };
                }

                return options.translationResult ?? {
                    translated_text: "Halo dunia"
                };
            }
        }
    };

    return { env, calls };
}

function request(path, options = {}) {
    const headers = new Headers(options.headers || {});

    if (options.auth !== false) {
        headers.set("Authorization", `Bearer ${TOKEN}`);
    }

    return new Request(`https://example.test${path}`, {
        method: options.method || "POST",
        headers,
        body: options.body
    });
}

async function readJson(response) {
    return await response.json();
}

function audioRequest(path = "/process", audio = "AQIDBA==") {
    return request(path, {
        headers: {
            "Content-Type": "application/json"
        },
        body: JSON.stringify({ audio })
    });
}

test("GET /health berhasil tanpa token", async () => {
    const { env } = mockEnv();

    const response = await worker.fetch(
        request("/health", { method: "GET", auth: false }),
        env
    );

    const body = await readJson(response);

    assert.equal(response.status, 200);
    assert.equal(body.ok, true);
    assert.equal(body.status, "online");
});

test("OPTIONS mengembalikan CORS preflight", async () => {
    const { env } = mockEnv();

    const response = await worker.fetch(
        request("/process", {
            method: "OPTIONS",
            auth: false
        }),
        env
    );

    assert.equal(response.status, 204);
    assert.equal(
        response.headers.get("Access-Control-Allow-Origin"),
        "*"
    );
});

test("Endpoint tidak dikenal mengembalikan 404", async () => {
    const { env } = mockEnv();

    const response = await worker.fetch(
        request("/unknown"),
        env
    );

    assert.equal(response.status, 404);
});

test("Metode HTTP salah mengembalikan 405", async () => {
    const { env } = mockEnv();

    const response = await worker.fetch(
        request("/process", { method: "GET" }),
        env
    );

    assert.equal(response.status, 405);
});

test("Token salah mengembalikan 401", async () => {
    const { env } = mockEnv();

    const response = await worker.fetch(
        new Request("https://example.test/process", {
            method: "POST",
            headers: {
                Authorization: "Bearer wrong-token"
            },
            body: "{}"
        }),
        env
    );

    assert.equal(response.status, 401);
});

test("Token tidak dikonfigurasi mengembalikan 401", async () => {
    const { env } = mockEnv();
    delete env.APP_TOKEN;

    const response = await worker.fetch(
        request("/process"),
        env
    );

    assert.equal(response.status, 401);
});

test("Audio Base64 berhasil diproses dan diterjemahkan", async () => {
    const { env, calls } = mockEnv();

    const response = await worker.fetch(
        audioRequest(),
        env
    );

    const body = await readJson(response);

    assert.equal(response.status, 200);
    assert.equal(body.ok, true);
    assert.equal(body.original, "Hello world");
    assert.equal(body.translated, "Halo dunia");
    assert.equal(body.source_lang, "en");
    assert.equal(body.target_lang, "id");
    assert.equal(calls.length, 2);
});


test("Konteks percakapan diteruskan ke Whisper", async () => {
    const { env, calls } = mockEnv();

    const context = Buffer.from(
        JSON.stringify([
            {
                language: "en",
                original: "We are discussing the delivery schedule."
            }
        ]),
        "utf8"
    ).toString("base64");

    const response = await worker.fetch(
        request("/process", {
            headers: {
                "Content-Type": "application/json",
                "X-Translation-Context": context
            },
            body: JSON.stringify({ audio: "AQIDBA==" })
        }),
        env
    );

    const body = await readJson(response);

    assert.equal(response.status, 200);
    assert.equal(body.original, "Hello world");
    assert.equal(body.translated, "Halo dunia");
    assert.equal(
        calls[0].input.initial_prompt,
        "We are discussing the delivery schedule."
    );
    assert.equal(calls.length, 2);
});

test("Konteks bahasa campuran hanya memakai bahasa terbaru", async () => {
    const { env, calls } = mockEnv();

    const context = Buffer.from(
        JSON.stringify([
            { language: "en", original: "Earlier English." },
            { language: "id", original: "Selamat pagi." },
            { language: "en", original: "Another English sentence." },
            { language: "id", original: "Apa kabar?" }
        ]),
        "utf8"
    ).toString("base64");

    const response = await worker.fetch(
        request("/process", {
            headers: {
                "Content-Type": "application/json",
                "X-Translation-Context": context
            },
            body: JSON.stringify({ audio: "AQIDBA==" })
        }),
        env
    );

    assert.equal(response.status, 200);
    assert.equal(
        calls[0].input.initial_prompt,
        "Selamat pagi. Apa kabar?"
    );
});

test("Bahasa konteks terbaru yang tidak dikenal diabaikan", async () => {
    const { env, calls } = mockEnv();

    const context = Buffer.from(
        JSON.stringify([
            { language: "en", original: "Previous English." },
            { language: "unknown-language", original: "Unknown language text." }
        ]),
        "utf8"
    ).toString("base64");

    const response = await worker.fetch(
        request("/process", {
            headers: {
                "Content-Type": "application/json",
                "X-Translation-Context": context
            },
            body: JSON.stringify({ audio: "AQIDBA==" })
        }),
        env
    );

    assert.equal(response.status, 200);
    assert.equal(
        Object.hasOwn(calls[0].input, "initial_prompt"),
        false
    );
});

test("Konteks Base64 rusak diabaikan dengan aman", async () => {
    const { env, calls } = mockEnv();

    const response = await worker.fetch(
        request("/process", {
            headers: {
                "Content-Type": "application/json",
                "X-Translation-Context": "%%%INVALID%%%"
            },
            body: JSON.stringify({ audio: "AQIDBA==" })
        }),
        env
    );

    assert.equal(response.status, 200);
    assert.equal(calls.length, 2);
    assert.equal(
        Object.hasOwn(calls[0].input, "initial_prompt"),
        false
    );
});

test("Endpoint transcribe tidak menggunakan konteks percakapan", async () => {
    const { env, calls } = mockEnv();

    const context = Buffer.from(
        JSON.stringify([
            {
                language: "en",
                original: "Previous conversation."
            }
        ]),
        "utf8"
    ).toString("base64");

    const response = await worker.fetch(
        request("/transcribe", {
            headers: {
                "Content-Type": "application/json",
                "X-Translation-Context": context
            },
            body: JSON.stringify({ audio: "AQIDBA==" })
        }),
        env
    );

    assert.equal(response.status, 200);
    assert.equal(
        Object.hasOwn(calls[0].input, "initial_prompt"),
        false
    );
});

test("Endpoint transcribe berhasil", async () => {
    const { env } = mockEnv();

    const response = await worker.fetch(
        audioRequest("/transcribe"),
        env
    );

    const body = await readJson(response);

    assert.equal(response.status, 200);
    assert.equal(body.service, "transcription");
    assert.equal(body.text, "Hello world");
});

test("Audio Base64 tidak valid mengembalikan 400", async () => {
    const { env } = mockEnv();

    const response = await worker.fetch(
        audioRequest("/process", "%%%INVALID%%%"),
        env
    );

    assert.equal(response.status, 400);
});

test("Audio kosong mengembalikan 400", async () => {
    const { env } = mockEnv();

    const response = await worker.fetch(
        audioRequest("/process", ""),
        env
    );

    assert.equal(response.status, 400);
});

test("JSON rusak mengembalikan 400", async () => {
    const { env } = mockEnv();

    const response = await worker.fetch(
        request("/process", {
            headers: {
                "Content-Type": "application/json"
            },
            body: "{invalid"
        }),
        env
    );

    assert.equal(response.status, 400);
});

test("Audio melebihi batas mengembalikan 413", async () => {
    const { env } = mockEnv();

    const response = await worker.fetch(
        request("/process", {
            headers: {
                "Content-Type": "application/octet-stream",
                "Content-Length": String(4 * 1024 * 1024)
            },
            body: new Uint8Array([1, 2, 3])
        }),
        env
    );

    assert.equal(response.status, 413);
});

test("Bahasa Whisper yang tidak dikenal mengembalikan 422", async () => {
    const { env } = mockEnv({
        whisperResult: {
            text: "Bonjour",
            transcription_info: {
                language: "unknown-language"
            }
        }
    });

    const response = await worker.fetch(
        audioRequest(),
        env
    );

    const body = await readJson(response);

    assert.equal(response.status, 422);
    assert.equal(body.ok, false);
});

test("Terjemahan langsung berhasil", async () => {
    const { env, calls } = mockEnv();

    const response = await worker.fetch(
        request("/translate", {
            headers: {
                "Content-Type": "application/json"
            },
            body: JSON.stringify({
                text: "Good morning",
                source_lang: "en"
            })
        }),
        env
    );

    const body = await readJson(response);

    assert.equal(response.status, 200);
    assert.equal(body.translated, "Halo dunia");
    assert.equal(calls.length, 1);
});

test("Teks kosong mengembalikan 400", async () => {
    const { env } = mockEnv();

    const response = await worker.fetch(
        request("/translate", {
            headers: {
                "Content-Type": "application/json"
            },
            body: JSON.stringify({ text: "   " })
        }),
        env
    );

    assert.equal(response.status, 400);
});

test("Bahasa sumber tidak didukung mengembalikan 422", async () => {
    const { env } = mockEnv();

    const response = await worker.fetch(
        request("/translate", {
            headers: {
                "Content-Type": "application/json"
            },
            body: JSON.stringify({
                text: "Hello",
                source_lang: "not-a-language"
            })
        }),
        env
    );

    assert.equal(response.status, 422);
});

test("Respons Whisper rusak mengembalikan 502", async () => {
    const { env } = mockEnv({
        whisperResult: {
            text: 12345
        }
    });

    const response = await worker.fetch(
        audioRequest(),
        env
    );

    assert.equal(response.status, 502);
});

test("Kegagalan AI mengembalikan 502", async () => {
    const { env } = mockEnv({ aiError: true });

    const response = await worker.fetch(
        audioRequest(),
        env
    );

    assert.equal(response.status, 502);
});

test("Respons terjemahan kosong mengembalikan 502", async () => {
    const { env } = mockEnv({
        translationResult: {
            translated_text: ""
        }
    });

    const response = await worker.fetch(
        audioRequest(),
        env
    );

    assert.equal(response.status, 502);
});

test("Audio tanpa ucapan tidak memanggil model terjemahan", async () => {
    const { env, calls } = mockEnv({
        whisperResult: {
            text: "",
            transcription_info: {
                language: "english"
            }
        }
    });

    const response = await worker.fetch(
        audioRequest(),
        env
    );

    const body = await readJson(response);

    assert.equal(response.status, 200);
    assert.equal(body.ok, true);
    assert.equal(body.original, "");
    assert.equal(calls.length, 1);
});
