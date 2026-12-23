package com.onestep.ai.videoletter;

import com.onestep.ai.client.AiResilientExecutor;
import com.onestep.ai.config.GmsAiProperties;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * SSAFY GMS OpenAI whisper-1 인메모리 STT 클라이언트.
 * 디스크 임시 파일을 생성하지 않고 RFC 7578 multipart byte[]를 버퍼링하여 Content-Length를 명시 전송한다(Cloudflare chunked 400 방지, NF1305).
 */
@Component
public class WhisperSttClient {

    private static final Logger log = LoggerFactory.getLogger(WhisperSttClient.class);
    private static final Set<String> SUPPORTED_EXTENSIONS = Set.of(
            ".flac", ".m4a", ".mp3", ".mp4", ".mpeg", ".mpga", ".oga", ".ogg", ".wav", ".webm"
    );
    private static final java.util.List<String> WHISPER_HALLUCINATION_PHRASES = java.util.List.of(
            "시청해주셔서", "다음영상", "영상에서만나", "구독과좋아요", "구독좋아요",
            "알림설정", "끝까지시청", "오늘영상은", "댓글로남겨", "구독자여러분",
            "한글자막", "자막제공", "배달의민족", "mbc뉴스", "kbs뉴스", "sbs뉴스",
            "ytn", "이덕영입니다", "영상편집", "아프리카tv",
            "부에서계속", "다음시간에", "다음이시간에"
    );

    record ResolvedAudioFormat(String filename, String mimeType) {
    }

    public record SttResult(String text, boolean failed, String errorReason) {
        public static SttResult ok(String text) {
            return new SttResult(text != null ? text.trim() : "", false, null);
        }

        public static SttResult empty() {
            return new SttResult("", false, null);
        }

        public static SttResult failed(String reason) {
            return new SttResult("", true, reason);
        }
    }

    private final RestClient gmsRestClient;
    private final GmsAiProperties properties;
    private final Executor aiAsyncExecutor;
    private final JsonMapper jsonMapper;

    public WhisperSttClient(
            @Qualifier("gmsOpenAiRestClient") RestClient gmsRestClient,
            GmsAiProperties properties,
            @Qualifier("aiAsyncExecutor") Executor aiAsyncExecutor,
            JsonMapper jsonMapper
    ) {
        this.gmsRestClient = gmsRestClient;
        this.properties = properties;
        this.aiAsyncExecutor = aiAsyncExecutor;
        this.jsonMapper = jsonMapper;
    }

    public SttResult transcribeWithResult(byte[] audioBytes, String filename, String mimeType, String promptHint) {
        if (audioBytes == null || audioBytes.length == 0) {
            return SttResult.empty();
        }
        if (properties.mockEnabled() || !properties.isApiKeyConfigured()) {
            return SttResult.ok("생일 축하해 정말 기뻐 보여");
        }

        ResolvedAudioFormat resolved = resolveAudioFormat(audioBytes, filename, mimeType);
        String boundary = "----OneStepSttBoundary" + UUID.randomUUID().toString().replace("-", "");
        byte[] payload = buildMultipartPayload(
                boundary, audioBytes, resolved, properties.sttModel(), promptHint
        );
        MediaType multipartType = MediaType.parseMediaType("multipart/form-data; boundary=" + boundary);

        Future<String> future = AiResilientExecutor.submit(aiAsyncExecutor, () -> gmsRestClient.post()
                .uri("/audio/transcriptions")
                .contentType(multipartType)
                .contentLength(payload.length)
                .body(payload)
                .retrieve()
                .body(String.class));
        try {
            String rawResponse = future.get(properties.timeoutSeconds(), TimeUnit.SECONDS);

            if (rawResponse == null || rawResponse.isBlank()) {
                return SttResult.empty();
            }
            JsonNode node = jsonMapper.readTree(rawResponse);
            if (isSilenceByVerboseSegments(node)) {
                log.info("[WhisperStt] verbose_json 무음 구간 감지 -> 빈 발화 처리: bytes={}, filename={}",
                        audioBytes.length, resolved.filename());
                return SttResult.empty();
            }
            String text = node.path("text").asString("").trim();
            if (text.isEmpty()) {
                return SttResult.empty();
            }
            if (isLikelyWhisperHallucination(text, promptHint, node)) {
                log.info("[WhisperStt] Whisper 무음 환각 필터링 -> 빈 발화 처리: text={}", text);
                return SttResult.empty();
            }
            return SttResult.ok(text);
        } catch (InterruptedException ex) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            log.warn("[WhisperStt] STT 변환 인터럽트: bytes={}, filename={}, mime={}",
                    audioBytes.length, resolved.filename(), resolved.mimeType());
            return SttResult.failed("interrupted");
        } catch (Exception ex) {
            future.cancel(true);
            Throwable cause = (ex instanceof ExecutionException && ex.getCause() != null)
                    ? ex.getCause()
                    : ex;
            if (cause instanceof RestClientResponseException rre) {
                int status = rre.getStatusCode().value();
                String body = rre.getResponseBodyAsString();
                String safeBody = body != null ? body : "";
                String lowerBody = safeBody.toLowerCase(Locale.ROOT);
                if (status == 400 && (lowerBody.contains("too short") || lowerBody.contains("minimum audio length"))) {
                    log.info("[WhisperStt] 너무 짧은 오디오로 빈 발화 처리: bytes={}, filename={}, mime={}",
                            audioBytes.length, resolved.filename(), resolved.mimeType());
                    return SttResult.empty();
                }
                log.warn("[WhisperStt] STT 변환 실패: status={}, bytes={}, filename={}, mime={}, reason={}",
                        status, audioBytes.length, resolved.filename(), resolved.mimeType(), safeBody);
                return SttResult.failed(status + " " + safeBody);
            }
            log.warn("[WhisperStt] STT 변환 실패: bytes={}, filename={}, mime={}, reason={}",
                    audioBytes.length, resolved.filename(), resolved.mimeType(), cause.getMessage());
            return SttResult.failed(cause.getMessage());
        }
    }

    static byte[] buildMultipartPayload(
            String boundary,
            byte[] audioBytes,
            String filename,
            String mimeType,
            String model,
            String promptHint
    ) {
        return buildMultipartPayload(boundary, audioBytes, resolveAudioFormat(audioBytes, filename, mimeType), model, promptHint);
    }

    private static byte[] buildMultipartPayload(
            String boundary,
            byte[] audioBytes,
            ResolvedAudioFormat resolved,
            String model,
            String promptHint
    ) {
        String safeName = resolved.filename();
        String resolvedMime = resolved.mimeType();
        String resolvedModel = (model == null || model.isBlank()) ? "whisper-1" : model.trim();

        ByteArrayOutputStream out = new ByteArrayOutputStream(audioBytes.length + 512);
        try {
            writeAscii(out, "--" + boundary + "\r\n");
            writeAscii(out, "Content-Disposition: form-data; name=\"file\"; filename=\"" + safeName + "\"\r\n");
            writeAscii(out, "Content-Type: " + resolvedMime + "\r\n\r\n");
            out.write(audioBytes);
            writeAscii(out, "\r\n");

            writeFormField(out, boundary, "model", resolvedModel);
            writeFormField(out, boundary, "language", "ko");
            writeFormField(out, boundary, "temperature", "0");
            writeFormField(out, boundary, "response_format", "verbose_json");
            if (promptHint != null && !promptHint.isBlank()) {
                writeFormField(out, boundary, "prompt", promptHint.trim());
            }

            writeAscii(out, "--" + boundary + "--\r\n");
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("multipart 본문 조립 실패", e);
        }
    }

    private static void writeFormField(ByteArrayOutputStream out, String boundary, String name, String value)
            throws IOException {
        writeAscii(out, "--" + boundary + "\r\n");
        writeAscii(out, "Content-Disposition: form-data; name=\"" + name + "\"\r\n");
        writeAscii(out, "Content-Type: text/plain; charset=UTF-8\r\n\r\n");
        out.write(value.getBytes(StandardCharsets.UTF_8));
        writeAscii(out, "\r\n");
    }

    private static void writeAscii(ByteArrayOutputStream out, String text) throws IOException {
        out.write(text.getBytes(StandardCharsets.UTF_8));
    }

    static ResolvedAudioFormat resolveAudioFormat(byte[] audioBytes, String filename, String mimeType) {
        String safeName = sanitizeFilename(filename);
        ResolvedAudioFormat magic = detectByMagicBytes(audioBytes);
        if (magic != null) {
            String normalizedName = ensureExtension(safeName, magic.filename());
            return new ResolvedAudioFormat(normalizedName, magic.mimeType());
        }

        String normalizedMime = normalizeMimeType(mimeType);
        String lowerName = safeName.toLowerCase(Locale.ROOT);
        boolean hasSupportedExt = SUPPORTED_EXTENSIONS.stream().anyMatch(lowerName::endsWith);
        if (hasSupportedExt) {
            String finalMime = normalizedMime != null ? normalizedMime : mimeTypeForExtension(safeName);
            return new ResolvedAudioFormat(safeName, finalMime);
        }

        String extFromMime = extensionForMimeType(normalizedMime);
        String finalMime = normalizedMime != null ? normalizedMime : "audio/webm";
        return new ResolvedAudioFormat(safeName + extFromMime, finalMime);
    }

    private static ResolvedAudioFormat detectByMagicBytes(byte[] b) {
        if (b == null || b.length < 2) {
            return null;
        }
        if (b.length >= 4
                && b[0] == 0x1A && b[1] == 0x45 && b[2] == (byte) 0xDF && b[3] == (byte) 0xA3) {
            return new ResolvedAudioFormat(".webm", "audio/webm");
        }
        if (b.length >= 12
                && b[4] == 'f' && b[5] == 't' && b[6] == 'y' && b[7] == 'p') {
            return new ResolvedAudioFormat(".mp4", "audio/mp4");
        }
        if (b.length >= 4
                && b[0] == 'O' && b[1] == 'g' && b[2] == 'g' && b[3] == 'S') {
            return new ResolvedAudioFormat(".ogg", "audio/ogg");
        }
        if (b.length >= 12
                && b[0] == 'R' && b[1] == 'I' && b[2] == 'F' && b[3] == 'F'
                && b[8] == 'W' && b[9] == 'A' && b[10] == 'V' && b[11] == 'E') {
            return new ResolvedAudioFormat(".wav", "audio/wav");
        }
        if (b.length >= 4
                && b[0] == 'f' && b[1] == 'L' && b[2] == 'a' && b[3] == 'C') {
            return new ResolvedAudioFormat(".flac", "audio/flac");
        }
        if ((b.length >= 3 && b[0] == 'I' && b[1] == 'D' && b[2] == '3')
                || ((b[0] & 0xFF) == 0xFF && (b[1] & 0xE0) == 0xE0)) {
            return new ResolvedAudioFormat(".mp3", "audio/mpeg");
        }
        return null;
    }

    private static String ensureExtension(String safeName, String requiredExt) {
        String lower = safeName.toLowerCase(Locale.ROOT);
        if (lower.endsWith(requiredExt)) {
            return safeName;
        }
        int dot = safeName.lastIndexOf('.');
        if (dot > 0) {
            return safeName.substring(0, dot) + requiredExt;
        }
        return safeName + requiredExt;
    }

    private static String normalizeMimeType(String mimeType) {
        if (mimeType == null || mimeType.isBlank()) {
            return null;
        }
        String cleaned = mimeType.trim().replaceAll("[\r\n]", "");
        int semi = cleaned.indexOf(';');
        if (semi >= 0) {
            cleaned = cleaned.substring(0, semi).trim();
        }
        if (cleaned.isEmpty()) {
            return null;
        }
        String lower = cleaned.toLowerCase(Locale.ROOT);
        String mapped = switch (lower) {
            case "video/webm" -> "audio/webm";
            case "video/mp4", "audio/x-m4a" -> "audio/mp4";
            case "audio/x-wav" -> "audio/wav";
            case "audio/mp3" -> "audio/mpeg";
            default -> lower;
        };
        return mapped.startsWith("audio/") ? mapped : null;
    }

    private static String extensionForMimeType(String normalizedMime) {
        if (normalizedMime == null) {
            return ".webm";
        }
        return switch (normalizedMime) {
            case "audio/mp4" -> ".mp4";
            case "audio/ogg" -> ".ogg";
            case "audio/wav" -> ".wav";
            case "audio/flac" -> ".flac";
            case "audio/mpeg" -> ".mp3";
            default -> ".webm";
        };
    }

    static boolean isSilenceByVerboseSegments(JsonNode node) {
        if (node == null) {
            return false;
        }
        JsonNode segments = node.path("segments");
        if (!segments.isArray() || segments.isEmpty()) {
            return false;
        }
        boolean allHighNoSpeech = true;
        double noSpeechSum = 0.0;
        double logProbSum = 0.0;
        int logProbCount = 0;
        for (JsonNode seg : segments) {
            double noSpeechProb = seg.path("no_speech_prob").asDouble(0.0);
            noSpeechSum += noSpeechProb;
            if (noSpeechProb < 0.75) {
                allHighNoSpeech = false;
            }
            if (seg.has("avg_logprob")) {
                logProbSum += seg.path("avg_logprob").asDouble(0.0);
                logProbCount++;
            }
        }
        if (allHighNoSpeech) {
            return true;
        }
        double avgNoSpeech = noSpeechSum / segments.size();
        double avgLogProb = logProbCount > 0 ? (logProbSum / logProbCount) : 0.0;
        return avgNoSpeech >= 0.80 && logProbCount > 0 && avgLogProb < -1.0;
    }

    static boolean isLikelyWhisperHallucination(String text, String promptHint) {
        return isLikelyWhisperHallucination(text, promptHint, null);
    }

    static boolean isLikelyWhisperHallucination(String text, String promptHint, JsonNode verboseNode) {
        if (text == null || text.isBlank()) {
            return false;
        }
        String compactText = compactForHallucinationCheck(text);
        if (compactText.isEmpty()) {
            return true;
        }
        for (String phrase : WHISPER_HALLUCINATION_PHRASES) {
            if (compactText.contains(phrase)) {
                return true;
            }
        }
        if (promptHint != null && !promptHint.isBlank()) {
            String compactPrompt = compactForHallucinationCheck(promptHint);
            if (!compactPrompt.isEmpty() && compactText.equals(compactPrompt)) {
                return true;
            }
            // 무음 구간에서 Whisper가 prompt의 일부(topicTitle 또는 targetSkill)만 반복 출력하는 부분 에코 환각 차단
            List<String> parts = java.util.Arrays.stream(promptHint.split(","))
                    .map(WhisperSttClient::compactForHallucinationCheck)
                    .filter(p -> p.length() >= 2)
                    .distinct()
                    .sorted(Comparator.comparingInt(String::length).reversed())
                    .toList();
            String remaining = compactText;
            int totalMatches = 0;
            int distinctMatched = 0;
            for (String compactPart : parts) {
                int occurrences = countOccurrences(remaining, compactPart);
                if (occurrences > 0) {
                    distinctMatched++;
                    totalMatches += occurrences;
                    remaining = remaining.replace(compactPart, "");
                }
            }
            if (remaining.isEmpty() && totalMatches > 0) {
                if (totalMatches >= 2 || distinctMatched >= 2) {
                    return true;
                }
                return hasLowSpeechConfidence(verboseNode);
            }
        }
        return false;
    }

    private static int countOccurrences(String text, String target) {
        int count = 0;
        int idx = 0;
        while ((idx = text.indexOf(target, idx)) >= 0) {
            count++;
            idx += target.length();
        }
        return count;
    }

    private static boolean hasLowSpeechConfidence(JsonNode node) {
        if (node == null) {
            return false;
        }
        JsonNode segments = node.path("segments");
        if (!segments.isArray() || segments.isEmpty()) {
            return false;
        }
        double noSpeechSum = 0.0;
        double logProbSum = 0.0;
        int logProbCount = 0;
        for (JsonNode seg : segments) {
            noSpeechSum += seg.path("no_speech_prob").asDouble(0.0);
            if (seg.has("avg_logprob")) {
                logProbSum += seg.path("avg_logprob").asDouble(0.0);
                logProbCount++;
            }
        }
        double avgNoSpeech = noSpeechSum / segments.size();
        double avgLogProb = logProbCount > 0 ? (logProbSum / logProbCount) : 0.0;
        return avgNoSpeech >= 0.50 || (logProbCount > 0 && avgLogProb < -0.70);
    }

    private static String compactForHallucinationCheck(String s) {
        return s.toLowerCase(Locale.ROOT).replaceAll("[^\\p{IsHangul}\\p{IsAlphabetic}\\p{IsDigit}]", "");
    }

    static String sanitizeFilename(String filename) {
        if (filename == null || filename.isBlank()) {
            return "speech.webm";
        }
        return filename.trim().replaceAll("[\r\n\"\\\\/]", "_");
    }

    private static String mimeTypeForExtension(String safeName) {
        String lower = safeName.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".mp3")) {
            return "audio/mpeg";
        }
        if (lower.endsWith(".wav")) {
            return "audio/wav";
        }
        if (lower.endsWith(".m4a") || lower.endsWith(".mp4")) {
            return "audio/mp4";
        }
        if (lower.endsWith(".ogg") || lower.endsWith(".oga")) {
            return "audio/ogg";
        }
        if (lower.endsWith(".flac")) {
            return "audio/flac";
        }
        return "audio/webm";
    }
}
