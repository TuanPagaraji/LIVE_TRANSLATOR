const MAX_AUDIO_BYTES = 3 * 1024 * 1024;
const MAX_TEXT_LENGTH = 10000;
const MAX_JSON_AUDIO_BODY_BYTES = 4 * 1024 * 1024 + 65536;

const WHISPER_MODEL = "@cf/openai/whisper-large-v3-turbo";
const TRANSLATION_MODEL = "@cf/zai-org/glm-4.7-flash";

class HttpError extends Error {
    constructor(message, status = 400) {
        super(message);
        this.name = "HttpError";
        this.status = status;
    }
}

function json(data, status = 200) {
    return new Response(JSON.stringify(data), {
        status,
        headers: {
            "Content-Type": "application/json; charset=utf-8",
            "Cache-Control": "no-store",
            "Access-Control-Allow-Origin": "*",
            "Access-Control-Allow-Headers": "Content-Type, Authorization, X-Translation-Context",
            "Access-Control-Allow-Methods": "GET, POST, OPTIONS"
        }
    });
}

function base64FromBytes(bytes) {
    let binary = "";
    const chunkSize = 0x8000;

    for (let i = 0; i < bytes.length; i += chunkSize) {
        binary += String.fromCharCode(
            ...bytes.subarray(i, i + chunkSize)
        );
    }

    return btoa(binary);
}

function normalizeSourceLanguage(language) {
    const value = String(language || "").trim().toLowerCase();

    if (LANGUAGE_CODES[value]) {
        return LANGUAGE_CODES[value];
    }

    if (Object.values(LANGUAGE_CODES).includes(value)) {
        return value;
    }

    return null;
}

async function readLimitedBody(request, maxBytes) {
    const contentLength = request.headers.get("Content-Length");

    if (contentLength !== null) {
        const declaredLength = Number(contentLength);

        if (
            Number.isFinite(declaredLength) &&
            declaredLength > maxBytes
        ) {
            throw new HttpError("Ukuran request terlalu besar.", 413);
        }
    }

    if (!request.body) {
        return new Uint8Array();
    }

    const reader = request.body.getReader();
    const chunks = [];
    let total = 0;

    try {
        while (true) {
            const { done, value } = await reader.read();

            if (done) break;

            total += value.length;

            if (total > maxBytes) {
                await reader.cancel();
                throw new HttpError(
                    "Ukuran request melebihi batas.",
                    413
                );
            }

            chunks.push(value);
        }
    } finally {
        reader.releaseLock();
    }

    const result = new Uint8Array(total);
    let offset = 0;

    for (const chunk of chunks) {
        result.set(chunk, offset);
        offset += chunk.length;
    }

    return result;
}

function decodeBase64Audio(value) {
    if (typeof value !== "string" || !value.trim()) {
        throw new HttpError("Field audio harus berisi Base64.");
    }

    let clean = value.trim();

    if (clean.startsWith("data:")) {
        const comma = clean.indexOf(",");

        if (
            comma < 0 ||
            !/^data:[^,]*;base64$/i.test(clean.slice(0, comma))
        ) {
            throw new HttpError("Format Data URI audio tidak valid.");
        }

        clean = clean.slice(comma + 1);
    }

    clean = clean.replace(/\s/g, "");

    const maxBase64Length = Math.ceil(MAX_AUDIO_BYTES / 3) * 4;

    if (clean.length > maxBase64Length) {
        throw new HttpError("Audio melebihi batas 3 MB.", 413);
    }

    if (
        clean.length === 0 ||
        clean.length % 4 !== 0 ||
        !/^(?:[A-Za-z0-9+/]{4})*(?:[A-Za-z0-9+/]{2}==|[A-Za-z0-9+/]{3}=)?$/.test(clean)
    ) {
        throw new HttpError("Format Base64 audio tidak valid.");
    }

    let binary;

    try {
        binary = atob(clean);
    } catch {
        throw new HttpError("Base64 audio tidak dapat dibaca.");
    }

    if (binary.length === 0) {
        throw new HttpError("Audio kosong.");
    }

    if (binary.length > MAX_AUDIO_BYTES) {
        throw new HttpError("Audio melebihi batas 3 MB.", 413);
    }

    return Uint8Array.from(
        binary,
        character => character.charCodeAt(0)
    );
}

async function readAudio(request) {
    const contentType = (
        request.headers.get("Content-Type") || ""
    ).toLowerCase();

    if (contentType.includes("application/json")) {
        const raw = await readLimitedBody(
            request,
            MAX_JSON_AUDIO_BODY_BYTES
        );

        let body;

        try {
            body = JSON.parse(new TextDecoder().decode(raw));
        } catch {
            throw new HttpError("Format JSON tidak valid.");
        }

        if (
            !body ||
            typeof body !== "object" ||
            Array.isArray(body)
        ) {
            throw new HttpError("Body JSON harus berupa objek.");
        }

        return decodeBase64Audio(body.audio);
    }

    const audio = await readLimitedBody(
        request,
        MAX_AUDIO_BYTES
    );

    if (audio.length === 0) {
        throw new HttpError("Audio kosong.");
    }

    return audio;
}

const LANGUAGE_CODES = {
    english: "en",
    spanish: "es",
    french: "fr",
    german: "de",
    italian: "it",
    portuguese: "pt",
    russian: "ru",
    japanese: "ja",
    chinese: "zh",
    korean: "ko",
    arabic: "ar",
    hindi: "hi",
    indonesian: "id",
    dutch: "nl",
    turkish: "tr",
    vietnamese: "vi",
    thai: "th",
    polish: "pl",
    ukrainian: "uk",
    swedish: "sv",
    danish: "da",
    finnish: "fi",
    norwegian: "no",
    greek: "el",
    hebrew: "he",
    czech: "cs",
    hungarian: "hu",
    romanian: "ro",
    bengali: "bn",
    persian: "fa",
    malay: "ms",
    catalan: "ca",
    croatian: "hr",
    slovak: "sk",
    slovenian: "sl",
    serbian: "sr",
    bulgarian: "bg",
    tamil: "ta",
    telugu: "te",
    marathi: "mr",
    urdu: "ur",
    swahili: "sw",
    afrikaans: "af",
    albanian: "sq",
    amharic: "am",
    armenian: "hy",
    assamese: "as",
    azerbaijani: "az",
    bashkir: "ba",
    basque: "eu",
    belarusian: "be",
    bosnian: "bs",
    burmese: "my",
    cantonese: "yue",
    filipino: "tl",
    galician: "gl",
    georgian: "ka",
    gujarati: "gu",
    hausa: "ha",
    hawaiian: "haw",
    icelandic: "is",
    indonesian: "id",
    javanese: "jw",
    kannada: "kn",
    kazakh: "kk",
    khmer: "km",
    lao: "lo",
    latin: "la",
    latvian: "lv",
    lithuanian: "lt",
    luxembourgish: "lb",
    malagasy: "mg",
    malayalam: "ml",
    maltese: "mt",
    maori: "mi",
    mongolian: "mn",
    myanmar: "my",
    nepali: "ne",
    occitan: "oc",
    pashto: "ps",
    punjabi: "pa",
    sindhi: "sd",
    sinhala: "si",
    somali: "so",
    sundanese: "su",
    tajik: "tg",
    tatar: "tt",
    tibetan: "bo",
    turkmen: "tk",
    uzbek: "uz",
    welsh: "cy",
    yiddish: "yi",
    yoruba: "yo"
};

async function transcribeAudio(audio, env) {
    let result;

    try {
        result = await env.AI.run(
            WHISPER_MODEL,
            {
                audio: base64FromBytes(audio),
                task: "transcribe",
                vad_filter: true,
                beam_size: 5,
                condition_on_previous_text: false,
                initial_prompt:
                    "Natural conversational speech. " +
                    "Preserve proper names, people's titles, " +
                    "geographical names and complete spoken words."
            }
        );
    } catch (error) {
        console.error("WHISPER ERROR:", error);
        throw new HttpError(
            "Layanan pengenalan suara sedang mengalami masalah.",
            502
        );
    }

    if (!result || typeof result !== "object") {
        throw new HttpError("Respons Whisper tidak valid.", 502);
    }

    if (
        result.text !== undefined &&
        typeof result.text !== "string"
    ) {
        throw new HttpError("Format hasil Whisper tidak valid.", 502);
    }

    const info = result.transcription_info || {};

    return {
        text: String(result.text || "").trim(),
        language: String(info.language || "").trim().toLowerCase(),
        language_probability:
            typeof info.language_probability === "number"
                ? info.language_probability
                : null,
        segments: Array.isArray(result.segments)
            ? result.segments
            : [],
        vtt: typeof result.vtt === "string"
            ? result.vtt
            : ""
    };
}



function readTranslationContext(request, sourceLang) {
    const encoded = request.headers.get("X-Translation-Context");

    if (!encoded || encoded.length > 12000) {
        return "";
    }

    try {
        const binary = atob(encoded);
        const bytes = Uint8Array.from(
            binary,
            character => character.charCodeAt(0)
        );

        const parsed = JSON.parse(
            new TextDecoder().decode(bytes)
        );

        if (!Array.isArray(parsed)) return "";

        const matching = parsed
            .filter(item =>
                item &&
                typeof item.original === "string" &&
                item.original.trim() &&
                normalizeSourceLanguage(item.language) === sourceLang
            )
            .slice(-4);

        let remaining = 1000;
        const selected = [];

        for (const item of matching.reverse()) {
            if (remaining <= 0) break;

            const text = item.original.trim().slice(0, remaining);
            if (!text) continue;

            selected.push(text);
            remaining -= text.length;
        }

        return selected.reverse().join("\n");
    } catch (error) {
        console.warn("TRANSLATION CONTEXT IGNORED:", error);
        return "";
    }
}

async function translateText(text, env, sourceLang, context = "") {
    let result;

    try {
        result = await env.AI.run(
            TRANSLATION_MODEL,
            {
                messages: [
                    {
                        role: "system",
                        content:
                            "You are a professional multilingual translator. " +
                            "Translate the user's source text into natural, " +
                            "accurate Indonesian. Preserve the exact meaning, " +
                            "names, titles, places, numbers and terminology. " +
                            "Do not summarize, explain, add information, or " +
                            "guess missing words. If the source is a sentence " +
                            "fragment, translate only that fragment naturally. " +
                            "Preserve emotion and punctuation. Return only " +
                            "the Indonesian translation."
                    },
                    {
                        role: "user",
                        content:
                            "Source language code: " + sourceLang +
                            "\nTarget language: Indonesian" +
                            (context
                                ? "\n\nPrevious dialogue context (same source language, for reference only):\n" + context +
                                  "\n\nUse the previous dialogue only to understand continuity, references, and grammar. " +
                                  "Do not translate, repeat, or include the previous dialogue in your answer."
                                : "") +
                            "\n\nTranslate ONLY this current audio chunk faithfully:\n" + text
                    }
                ],
                temperature: 0.1,
                max_completion_tokens: 512
            }
        );
    } catch (error) {
        console.error("GLM TRANSLATION ERROR:", error);
        throw new HttpError(
            "Layanan penerjemahan sedang mengalami masalah.",
            502
        );
    }

    let translated = "";

    if (
        result &&
        Array.isArray(result.choices) &&
        result.choices.length > 0
    ) {
        translated = result.choices[0]?.message?.content || "";
    }

    if (!translated && typeof result?.response === "string") {
        translated = result.response;
    }

    translated = String(translated || "")
        .replace(/^```(?:text)?\s*/i, "")
        .replace(/\s*```$/, "")
        .trim();

    if (!translated) {
        throw new HttpError(
            "Respons penerjemahan kosong.",
            502
        );
    }

    return translated;
}

function corsPreflight() {
    return new Response(null, {
        status: 204,
        headers: {
            "Access-Control-Allow-Origin": "*",
            "Access-Control-Allow-Headers": "Content-Type, Authorization, X-Translation-Context",
            "Access-Control-Allow-Methods": "GET, POST, OPTIONS",
            "Access-Control-Max-Age": "86400"
        }
    });
}

export default {
    async fetch(request, env) {
        const url = new URL(request.url);
        const path = url.pathname;

        if (request.method === "OPTIONS") {
            return corsPreflight();
        }

        if (path === "/" || path === "/health") {
            if (request.method !== "GET") {
                return json({
                    ok: false,
                    error: "Gunakan GET."
                }, 405);
            }

            return json({
                ok: true,
                service: "LIVE TRANSLATOR AI",
                provider: "Cloudflare Workers AI",
                models: {
                    transcription: WHISPER_MODEL,
                    translation: TRANSLATION_MODEL
                },
                endpoints: [
                    "/health",
                    "/transcribe",
                    "/translate",
                    "/process"
                ],
                status: "online"
            });
        }

        if (!["/transcribe", "/translate", "/process"].includes(path)) {
            return json({
                ok: false,
                error: "Endpoint tidak ditemukan."
            }, 404);
        }

        if (request.method !== "POST") {
            return json({
                ok: false,
                error: "Gunakan metode POST."
            }, 405);
        }

        if (
            typeof env.APP_TOKEN !== "string" ||
            !env.APP_TOKEN ||
            request.headers.get("Authorization") !== `Bearer ${env.APP_TOKEN}`
        ) {
            return json({
                ok: false,
                error: "Unauthorized."
            }, 401);
        }

        try {
            if (path === "/transcribe" || path === "/process") {
                const audio = await readAudio(request);

                const transcription = await transcribeAudio(
                    audio,
                    env
                );

                if (!transcription.text) {
                    return json({
                        ok: true,
                        service: path === "/process"
                            ? "audio_translation"
                            : "transcription",
                        text: "",
                        original: "",
                        translated: "",
                        message: "Tidak ditemukan ucapan.",
                        detected_language:
                            transcription.language || null,
                        language_probability:
                            transcription.language_probability,
                        segments: transcription.segments,
                        vtt: transcription.vtt
                    });
                }

                if (path === "/transcribe") {
                    return json({
                        ok: true,
                        service: "transcription",
                        text: transcription.text,
                        detected_language:
                            transcription.language || null,
                        language_probability:
                            transcription.language_probability,
                        segments: transcription.segments,
                        vtt: transcription.vtt
                    });
                }

                const detectedLanguage = transcription.language;
                const sourceLang = normalizeSourceLanguage(
                    detectedLanguage
                );

                if (!sourceLang) {
                    return json({
                        ok: false,
                        service: "audio_translation",
                        error: "Bahasa sumber tidak dikenali atau belum didukung.",
                        detected_language: detectedLanguage || null,
                        language_probability:
                            transcription.language_probability
                    }, 422);
                }

                const translationContext = path === "/process"
                    ? readTranslationContext(request, sourceLang)
                    : "";

                const translated = await translateText(
                    transcription.text,
                    env,
                    sourceLang,
                    translationContext
                );

                return json({
                    ok: true,
                    service: "audio_translation",
                    original: transcription.text,
                    translated,
                    source_lang: sourceLang,
                    detected_language: detectedLanguage,
                    language_probability:
                        transcription.language_probability,
                    target_lang: "id",
                    segments: transcription.segments,
                    vtt: transcription.vtt
                });
            }

            if (path === "/translate") {
                const raw = await readLimitedBody(
                    request,
                    MAX_TEXT_LENGTH * 4 + 4096
                );

                let body;

                try {
                    body = JSON.parse(new TextDecoder().decode(raw));
                } catch {
                    throw new HttpError("Format JSON tidak valid.");
                }

                if (
                    !body ||
                    typeof body !== "object" ||
                    Array.isArray(body)
                ) {
                    throw new HttpError("Body JSON harus berupa objek.");
                }

                if (typeof body.text !== "string") {
                    throw new HttpError("Field text harus berupa string.");
                }

                const text = body.text.trim();

                if (!text) {
                    throw new HttpError("Teks tidak boleh kosong.");
                }

                if (text.length > MAX_TEXT_LENGTH) {
                    throw new HttpError("Teks terlalu panjang.", 413);
                }

                const sourceLang = normalizeSourceLanguage(
                    body.source_lang || "en"
                );

                if (!sourceLang) {
                    throw new HttpError(
                        "Bahasa sumber tidak didukung.",
                        422
                    );
                }

                const translated = await translateText(
                    text,
                    env,
                    sourceLang
                );

                return json({
                    ok: true,
                    service: "translation",
                    original: text,
                    translated,
                    source_lang: sourceLang,
                    target_lang: "id"
                });
            }

        } catch (error) {
            if (error instanceof HttpError) {
                return json({
                    ok: false,
                    error: error.message
                }, error.status);
            }

            console.error("LIVE TRANSLATOR UNEXPECTED ERROR:", error);

            return json({
                ok: false,
                error: "Terjadi kesalahan internal pada layanan."
            }, 500);
        }

        return json({
            ok: false,
            error: "Permintaan tidak dapat diproses."
        }, 400);
    }
};
