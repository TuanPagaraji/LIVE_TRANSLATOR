const MAX_AUDIO_BYTES = 3 * 1024 * 1024;
const MAX_TEXT_LENGTH = 10000;

function json(data, status = 200) {
    return new Response(JSON.stringify(data), {
        status,
        headers: {
            "Content-Type": "application/json; charset=utf-8",
            "Cache-Control": "no-store",
            "Access-Control-Allow-Origin": "*",
            "Access-Control-Allow-Headers": "Content-Type, Authorization",
            "Access-Control-Allow-Methods": "GET, POST, OPTIONS"
        }
    });
}

function base64FromBytes(bytes) {
    let binary = "";
    const chunkSize = 0x8000;

    for (let i = 0; i < bytes.length; i += chunkSize) {
        const chunk = bytes.subarray(i, i + chunkSize);
        binary += String.fromCharCode(...chunk);
    }

    return btoa(binary);
}

async function readAudio(request) {
    const contentType = (
        request.headers.get("Content-Type") || ""
    ).toLowerCase();

    if (contentType.includes("application/json")) {
        const body = await request.json();

        if (typeof body.audio !== "string") {
            throw new Error("Field audio harus berupa Base64.");
        }

        const clean = body.audio.replace(/^data:.*?;base64,/, "");

        if (clean.length > MAX_AUDIO_BYTES * 1.4) {
            throw new Error("Audio terlalu besar. Maksimal 3 MB.");
        }

        const binary = atob(clean);

        return Uint8Array.from(
            binary,
            character => character.charCodeAt(0)
        );
    }

    return new Uint8Array(await request.arrayBuffer());
}

export default {
    async fetch(request, env) {
        const url = new URL(request.url);
        const path = url.pathname;

        if (request.method === "OPTIONS") {
            return new Response(null, {
                status: 204,
                headers: {
                    "Access-Control-Allow-Origin": "*",
                    "Access-Control-Allow-Headers": "Content-Type, Authorization",
                    "Access-Control-Allow-Methods": "GET, POST, OPTIONS"
                }
            });
        }

        if (path === "/" || path === "/health") {
            return json({
                ok: true,
                service: "LIVE TRANSLATOR AI",
                provider: "Cloudflare Workers AI",
                models: {
                    transcription: "@cf/openai/whisper-large-v3-turbo",
                    translation: "@cf/meta/m2m100-1.2b"
                },
                status: "online"
            });
        }

        if (!["/transcribe", "/translate", "/process"].includes(path)) {
            return json({
                ok: false,
                error: "Endpoint tidak ditemukan."
            }, 404);
        }

        const auth = request.headers.get("Authorization") || "";

        if (!env.APP_TOKEN || auth !== `Bearer ${env.APP_TOKEN}`) {
            return json({
                ok: false,
                error: "Unauthorized."
            }, 401);
        }

        if (request.method !== "POST") {
            return json({
                ok: false,
                error: "Gunakan metode POST."
            }, 405);
        }

        try {
            if (path === "/transcribe") {
                const audio = await readAudio(request);

                if (audio.length === 0) {
                    return json({
                        ok: false,
                        error: "Audio kosong."
                    }, 400);
                }

                if (audio.length > MAX_AUDIO_BYTES) {
                    return json({
                        ok: false,
                        error: "Audio melebihi batas 3 MB."
                    }, 413);
                }

                const result = await env.AI.run(
                    "@cf/openai/whisper-large-v3-turbo",
                    {
                        audio: base64FromBytes(audio),
                        task: "transcribe",
                        vad_filter: true
                    }
                );

                return json({
                    ok: true,
                    service: "transcription",
                    text: result.text || "",
                    segments: result.segments || []
                });
            }

            if (path === "/translate" || path === "/process") {
                const body = await request.json();
                const text = String(body.text || "").trim();

                if (!text) {
                    return json({
                        ok: false,
                        error: "Teks tidak boleh kosong."
                    }, 400);
                }

                if (text.length > MAX_TEXT_LENGTH) {
                    return json({
                        ok: false,
                        error: "Teks terlalu panjang."
                    }, 413);
                }

                const sourceLang = String(
                    body.source_lang || "en"
                ).toLowerCase();

                const result = await env.AI.run(
                    "@cf/meta/m2m100-1.2b",
                    {
                        text,
                        source_lang: sourceLang,
                        target_lang: "id"
                    }
                );

                return json({
                    ok: true,
                    service: "translation",
                    original: text,
                    translated: result.translated_text || "",
                    source_lang: sourceLang,
                    target_lang: "id"
                });
            }

        } catch (error) {
            return json({
                ok: false,
                error: error.message || "Terjadi kesalahan pada AI."
            }, 500);
        }
    }
};
