package com.onestep.ai.topic;

import com.onestep.ai.client.AiExecutionResult;
import com.onestep.ai.client.AiResilientExecutor;
import com.onestep.ai.common.guardrail.ChildSafeJsonOutputGuardrail;
import com.onestep.ai.common.model.EmotionType;
import com.onestep.ai.common.model.PlaceCode;
import com.onestep.ai.config.GmsAiProperties;
import com.onestep.ai.safety.SafetyBlockedException;
import com.onestep.ai.safety.SafetyCheckResult;
import com.onestep.ai.safety.SafetyGuardService;
import com.onestep.ai.safety.SafetyInputGuardrail;
import com.onestep.ai.topic.TopicSummarizeResponse.FirstTurnPreview;
import com.onestep.ai.topic.TopicSummarizeResponse.PreviewChoice;
import dev.langchain4j.guardrail.InputGuardrailException;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.service.AiServices;
import dev.langchain4j.service.SystemMessage;
import dev.langchain4j.service.UserMessage;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 보호자가 입력한 조건(장소, 감정, 제목 힌트, 목표 기술, 난이도, 자유 메모)과 아동 맥락을 바탕으로
 * practice_topics 초안 + 1턴 미리 보기 + 지도 팁을 생성하는 서비스.
 * 사용자 확정 모델인 gpt-4.1(chatDialogueModel)을 사용하며, Mock/오류/타임아웃 시에도 규칙 기반 초안을 안전 반환한다.
 */
@Service
public class TopicPromptSummarizerService {

    private static final List<String> STANDARD_SKILLS = List.of(
            "감정 알아차리기", "상황 이해하기", "위로하기", "사과하기", "부탁·거절하기", "차례 지키기",
            "감정 공감", "함께 화내주기", "놀람 반응하기", "정중한 거절", "차례 기다리기"
    );

    interface TopicSummarizerAi {
        @SystemMessage("""
                당신은 대한민국 아동발달센터의 사회성 연습 주제 설계 도우미입니다.
                보호자가 선택한 장소·감정·제목 힌트·목표 기술·난이도·선택 메모와 아동 정보를 반영해
                practice_topics 초안, 1턴 예상 대사 미리 보기, 짧은 가정 지도 팁을 순수 JSON 객체로 반환하세요.
                마크다운 코드블록(```)과 이모지, 과장된 감탄사는 절대 쓰지 마세요.
                비난 표현("틀렸어", "오답이다" 등)과 폭력·위험 묘사는 절대 포함하지 마세요.
                - title: 25자 이내 자연스러운 상황 제목 (제외 목록과 겹치지 않게)
                - npcEmotion: HAPPY|SAD|ANGRY|SURPRISED|NEUTRAL 중 하나
                - situation: 어떤 일이 있었고 왜 그런 감정을 느끼는지 구체적이고 공감 가는 일상 에피소드 2~3문장(최대 300자). 아동 표현단계(comm_level)/난이도 1은 단순·명확한 사건, 2는 일상 속 또래 에피소드, 3은 앞뒤 맥락과 마음이 담긴 상황으로 구성하세요.
                - targetSkill: 보호자 선호 기술이 주어지면 유지하고, 없으면 적절한 기술명(예: 감정 알아차리기, 위로하기, 사과하기, 부탁·거절하기, 차례 지키기, 감정 공감)
                - difficulty: 1~3 정수 (보호자 선호 난이도가 주어지면 유지)
                - firstTurnPreview.npcLine: 1턴에서 NPC 친구가 아동에게 말 거는 자연스러운 또래 반말 구어체(2~3문장, 단어를 딱딱 끊지 않는 온전한 문장)
                - firstTurnPreview.choices: 정확히 3개 (아동 표현단계에 맞는 자연스러운 또래 반말 문구, 권장 반응 1개 recommended=true, 아쉬운 반응 1개 recommended=false, 마지막 "잘 모르겠어" recommended=false)
                - coachingTip: 보호자를 위한 차분하고 실용적인 1문장 지도 팁

                JSON 형식:
                {"title":"...","npcEmotion":"SAD","situation":"...","targetSkill":"위로하기","difficulty":2,"firstTurnPreview":{"npcLine":"...","choices":[{"text":"...","recommended":true},{"text":"...","recommended":false},{"text":"잘 모르겠어","recommended":false}]},"coachingTip":"..."}
                """)
        String summarize(@UserMessage String userPrompt);
    }

    private final GmsAiProperties properties;
    private final TopicSummarizerAi summarizerAi;
    private final AiResilientExecutor resilientExecutor;
    private final SafetyGuardService safetyGuardService;
    private final ChildSafeJsonOutputGuardrail outputGuardrail;
    private final JsonMapper jsonMapper;

    public TopicPromptSummarizerService(
            GmsAiProperties properties,
            @Qualifier("chatDialogueModel") ChatModel topicModel,
            AiResilientExecutor resilientExecutor,
            SafetyGuardService safetyGuardService,
            SafetyInputGuardrail safetyInputGuardrail,
            ChildSafeJsonOutputGuardrail outputGuardrail,
            JsonMapper jsonMapper
    ) {
        this.properties = properties;
        this.summarizerAi = AiServices.builder(TopicSummarizerAi.class)
                .chatModel(topicModel)
                .inputGuardrails(safetyInputGuardrail)
                .build();
        this.resilientExecutor = resilientExecutor;
        this.safetyGuardService = safetyGuardService;
        this.outputGuardrail = outputGuardrail;
        this.jsonMapper = jsonMapper;
    }

    public TopicSummarizeResponse summarize(TopicSummarizeRequest request) {
        long startNanos = System.nanoTime();
        TopicSummarizeRequest req = request != null
                ? request
                : new TopicSummarizeRequest(PlaceCode.PLAYGROUND, "", null);

        String safetyTarget = buildSafetyCheckText(req);
        if (properties.mockEnabled() || !properties.isApiKeyConfigured()) {
            if (!safetyTarget.isBlank()) {
                SafetyCheckResult safety = safetyGuardService.checkText(safetyTarget);
                if (safety.blocked()) {
                    return blockedResponse(req, safety.stabilizingMessage(), elapsedMs(startNanos));
                }
            }
            return deterministicSummary(req, false, elapsedMs(startNanos));
        }

        String prompt = buildUserPrompt(req);
        AiExecutionResult<TopicSummarizeResponse> result = resilientExecutor.execute(
                () -> callAndParse(prompt, req),
                res -> res != null && (res.blocked() || (res.title() != null && !res.title().isBlank()
                        && res.situation() != null && !res.situation().isBlank())),
                () -> deterministicSummary(req, true, 0L)
        );

        TopicSummarizeResponse data = result.data();
        if (data.blocked()) {
            return new TopicSummarizeResponse(
                    null, data.npcEmotion(), null, data.targetSkill(), data.difficulty(),
                    false, true, data.stabilizingMessage(), result.elapsedMs(),
                    null, null
            );
        }
        return new TopicSummarizeResponse(
                data.title(),
                data.npcEmotion(),
                data.situation(),
                data.targetSkill(),
                data.difficulty(),
                result.fallback(),
                false,
                null,
                result.elapsedMs(),
                data.firstTurnPreview(),
                data.coachingTip()
        );
    }

    private static String buildSafetyCheckText(TopicSummarizeRequest req) {
        return (req.rawGuardianPrompt().trim() + " " + req.titleHint().trim()).trim();
    }

    private static TopicSummarizeResponse blockedResponse(
            TopicSummarizeRequest req,
            String stabilizingMessage,
            long elapsedMs
    ) {
        return new TopicSummarizeResponse(
                null,
                req.preferredEmotion() != null ? req.preferredEmotion() : EmotionType.NEUTRAL,
                null,
                req.preferredSkill().isBlank() ? "감정 공감" : clampText(req.preferredSkill(), 100),
                req.preferredDifficulty() != null ? Math.clamp(req.preferredDifficulty(), 1, 3) : 1,
                false,
                true,
                stabilizingMessage,
                elapsedMs,
                null,
                null
        );
    }

    private TopicSummarizeResponse callAndParse(String prompt, TopicSummarizeRequest req) {
        String raw;
        try {
            raw = summarizerAi.summarize(prompt);
        } catch (InputGuardrailException ex) {
            if (ex.getCause() instanceof SafetyBlockedException blockedEx) {
                return blockedResponse(req, blockedEx.getSafetyResult().stabilizingMessage(), 0L);
            }
            throw ex;
        }
        if (!outputGuardrail.validateRawText(raw).isSuccess()) {
            throw new IllegalArgumentException("OutputGuardrail 검증 실패");
        }
        String cleaned = ChildSafeJsonOutputGuardrail.stripMarkdownFence(raw);
        JsonNode root = jsonMapper.readTree(cleaned);

        EmotionType emotion = EmotionType.parseOrDefault(
                root.path("npcEmotion").asString(null),
                req.preferredEmotion() != null ? req.preferredEmotion() : inferEmotion(buildSafetyCheckText(req))
        );
        String title = clampText(root.path("title").asString(""), 100);
        String situation = clampText(root.path("situation").asString(""), 500);
        String fallbackSkill = inferSkill(emotion, buildSafetyCheckText(req));
        String targetSkill = resolvePreferredOrNormalizedSkill(
                req.preferredSkill(),
                root.path("targetSkill").asString(null),
                fallbackSkill
        );
        int defaultDiff = req.preferredDifficulty() != null
                ? Math.clamp(req.preferredDifficulty(), 1, 3)
                : inferDifficulty(buildSafetyCheckText(req));
        int difficulty = Math.clamp(root.path("difficulty").asInt(defaultDiff), 1, 3);
        FirstTurnPreview preview = parsePreview(root.path("firstTurnPreview"), req.placeCode(), emotion);
        String coachingTip = clampText(root.path("coachingTip").asString(""), 220);
        if (coachingTip.isBlank()) {
            coachingTip = defaultCoachingTip(emotion);
        }

        return new TopicSummarizeResponse(
                title, emotion, situation, targetSkill, difficulty,
                false, false, null, 0L, preview, coachingTip
        );
    }

    private FirstTurnPreview parsePreview(JsonNode previewNode, PlaceCode placeCode, EmotionType emotion) {
        if (previewNode == null || !previewNode.isObject()) {
            return defaultPreview(placeCode, emotion);
        }
        String npcLine = clampText(previewNode.path("npcLine").asString(""), 200);
        List<PreviewChoice> choices = new ArrayList<>();
        JsonNode choicesNode = previewNode.path("choices");
        if (choicesNode.isArray()) {
            for (JsonNode c : choicesNode) {
                String text = clampText(c.path("text").asString(""), 80);
                if (!text.isBlank()) {
                    choices.add(new PreviewChoice(text, c.path("recommended").asBoolean(false)));
                }
            }
        }
        if (npcLine.isBlank() || choices.size() < 2) {
            return defaultPreview(placeCode, emotion);
        }
        return new FirstTurnPreview(npcLine, choices.stream().limit(3).toList());
    }

    private String buildUserPrompt(TopicSummarizeRequest req) {
        String placeLabel = req.placeCode() == PlaceCode.BAKERY ? "빵집(지유)" : "놀이터(민수)";
        String preferredHint = req.preferredEmotion() != null
                ? "우선 감정: " + req.preferredEmotion().name()
                : "감정 자동 선택(HAPPY|SAD|ANGRY|SURPRISED|NEUTRAL)";
        String titleLine = req.titleHint().isBlank() ? "없음" : req.titleHint().trim();
        String skillLine = req.preferredSkill().isBlank() ? "자동 선택" : req.preferredSkill().trim();
        String diffLine = req.preferredDifficulty() != null ? String.valueOf(Math.clamp(req.preferredDifficulty(), 1, 3)) : "자동 선택";
        String memoLine = req.rawGuardianPrompt().isBlank() ? "(비어 있음 — 장소·감정·조건에 맞게 새로 제안)" : req.rawGuardianPrompt().trim();

        String childLine = "미제공";
        if (req.childProfile() != null) {
            ChildProfileContext cp = req.childProfile();
            childLine = "별명=%s, 만 %d세, 표현단계(comm_level)=%d, 관심사=%s".formatted(
                    cp.nickname(), cp.age(), cp.commLevel(),
                    cp.interests() != null && !cp.interests().isBlank() ? cp.interests() : "일반 놀이"
            );
        }

        Set<String> excluded = new LinkedHashSet<>();
        for (String t : req.excludeTitles()) {
            if (t != null && !t.isBlank()) {
                excluded.add(t.trim());
            }
        }
        for (String t : req.recentTopicTitles()) {
            if (t != null && !t.isBlank()) {
                excluded.add(t.trim());
            }
        }
        String excludeLine = excluded.isEmpty() ? "없음" : String.join(", ", excluded);

        return """
                장소/NPC: %s
                %s
                제목 힌트: %s
                선호 목표 기술: %s
                선호 난이도: %s
                아동 정보: %s
                제외할 기존/최근 제목: %s
                보호자 자유 메모: %s
                """.formatted(placeLabel, preferredHint, titleLine, skillLine, diffLine, childLine, excludeLine, memoLine);
    }

    private TopicSummarizeResponse deterministicSummary(TopicSummarizeRequest req, boolean fallback, long elapsedMs) {
        String text = req.rawGuardianPrompt().trim();
        String combined = buildSafetyCheckText(req);
        EmotionType emotion = req.preferredEmotion() != null
                ? req.preferredEmotion()
                : inferEmotion(combined);
        String skill = !req.preferredSkill().isBlank()
                ? clampText(req.preferredSkill(), 100)
                : inferSkill(emotion, combined);
        int difficulty = req.preferredDifficulty() != null
                ? Math.clamp(req.preferredDifficulty(), 1, 3)
                : inferDifficulty(combined);

        Set<String> excluded = new LinkedHashSet<>();
        req.excludeTitles().stream().filter(t -> t != null && !t.isBlank()).map(String::trim).forEach(excluded::add);
        req.recentTopicTitles().stream().filter(t -> t != null && !t.isBlank()).map(String::trim).forEach(excluded::add);

        if (text.isEmpty()) {
            DraftPreset preset = pickPreset(req.placeCode(), emotion, req.titleHint(), excluded);
            String title = !req.titleHint().isBlank() && !excluded.contains(req.titleHint().trim())
                    ? clampText(req.titleHint(), 100)
                    : preset.title();
            String finalSkill = !req.preferredSkill().isBlank() ? skill : preset.skill();
            return new TopicSummarizeResponse(
                    title,
                    emotion,
                    preset.situation(),
                    finalSkill,
                    difficulty,
                    fallback,
                    false,
                    null,
                    elapsedMs,
                    preset.preview(),
                    preset.tip()
            );
        }

        String title = !req.titleHint().isBlank() && !excluded.contains(req.titleHint().trim())
                ? clampText(req.titleHint(), 100)
                : buildCompactTitle(text, emotion);
        String npc = req.placeCode() == PlaceCode.BAKERY ? "지유" : "민수";
        String place = req.placeCode() == PlaceCode.BAKERY ? "빵집" : "놀이터";
        String situation = text.length() <= 480
                ? "%s에서 %s와 관련된 상황: %s".formatted(place, npc, text)
                : text.substring(0, 477) + "...";
        return new TopicSummarizeResponse(
                title,
                emotion,
                clampText(situation, 500),
                skill,
                difficulty,
                fallback,
                false,
                null,
                elapsedMs,
                defaultPreview(req.placeCode(), emotion),
                defaultCoachingTip(emotion)
        );
    }

    private record DraftPreset(String title, String situation, String skill, FirstTurnPreview preview, String tip) {
    }

    private static DraftPreset pickPreset(PlaceCode placeCode, EmotionType emotion, String titleHint, Set<String> excluded) {
        String npc = placeCode == PlaceCode.BAKERY ? "지유" : "민수";
        String place = placeCode == PlaceCode.BAKERY ? "빵집" : "놀이터";

        List<DraftPreset> pool = switch (emotion) {
            case SAD -> List.of(
                    new DraftPreset(
                            npc + "가 아끼던 간식을 떨어뜨렸어요",
                            place + "에서 " + npc + "가 좋아하던 간식을 바닥에 떨어뜨려 먹지 못하게 되며 속상해하는 상황입니다.",
                            "위로하기",
                            new FirstTurnPreview(
                                    "어떡해… 내가 제일 좋아하던 건데 떨어져 버렸어.",
                                    List.of(
                                            new PreviewChoice("많이 속상했겠다, 같이 정리할까?", true),
                                            new PreviewChoice("왜 조심하지 않았어?", false),
                                            new PreviewChoice("잘 모르겠어", false)
                                    )
                            ),
                            "정답을 먼저 말하기보다 친구 기분이 어떨지 한 번 물어본 뒤 5초 기다려 주세요."
                    ),
                    new DraftPreset(
                            npc + "가 기다리던 물건이 다 팔렸어요",
                            place + "에서 오래 기다리던 것이 품절되어 " + npc + "가 풀이 죽고 아쉬워하는 상황입니다.",
                            "위로하기",
                            new FirstTurnPreview(
                                    "오늘 꼭 해 보고 싶었는데 다 끝나 버렸대…",
                                    List.of(
                                            new PreviewChoice("아쉽겠다, 다른 걸 같이 골라볼까?", true),
                                            new PreviewChoice("그냥 집에 가면 되지", false),
                                            new PreviewChoice("잘 모르겠어", false)
                                    )
                            ),
                            "아쉬운 마음을 먼저 인정해 준 뒤 대안을 제안하는 짧은 문장을 모델링해 주세요."
                    )
            );
            case ANGRY -> List.of(
                    new DraftPreset(
                            npc + "가 순서를 놓쳐서 속상해요",
                            place + "에서 오래 줄을 섰는데 차례를 놓쳐 " + npc + "가 얼굴을 찌푸리며 화가 난 상황입니다.",
                            "차례 지키기",
                            new FirstTurnPreview(
                                    "내가 먼저 기다리고 있었는데 왜 먼저 하는 거야!",
                                    List.of(
                                            new PreviewChoice("답답하겠다, 같이 차례 물어보자", true),
                                            new PreviewChoice("그냥 밀고 먼저 해", false),
                                            new PreviewChoice("잘 모르겠어", false)
                                    )
                            ),
                            "감정이 크게 올라올 때는 말하기 전 3초 숨을 고른 뒤 요청 표현으로 바꿔 보게 하세요."
                    ),
                    new DraftPreset(
                            npc + "와 약속한 규칙을 지켜요",
                            place + "에서 놀이 규칙이 갑자기 바뀌어 " + npc + "가 억울하고 화가 난 상황입니다.",
                            "부탁·거절하기",
                            new FirstTurnPreview(
                                    "아까랑 다르게 하면 반칙이잖아!",
                                    List.of(
                                            new PreviewChoice("속상하겠다, 다시 규칙 정하자", true),
                                            new PreviewChoice("나랑 안 놀 거야", false),
                                            new PreviewChoice("잘 모르겠어", false)
                                    )
                            ),
                            "화난 마음을 짧은 문장으로 표현하게 격려하고 대체 행동을 함께 골라 보세요."
                    )
            );
            case SURPRISED -> List.of(
                    new DraftPreset(
                            npc + "가 큰 소리에 깜짝 놀랐어요",
                            place + "에서 갑자기 큰 소리가 나서 " + npc + "가 눈을 크게 뜨며 놀란 상황입니다.",
                            "놀람 반응하기",
                            new FirstTurnPreview(
                                    "어! 방금 무슨 소리가 났지? 깜짝 놀랐어.",
                                    List.of(
                                            new PreviewChoice("놀랐구나, 괜찮아?", true),
                                            new PreviewChoice("아무것도 아니야 무시해", false),
                                            new PreviewChoice("잘 모르겠어", false)
                                    )
                            ),
                            "눈이 커지고 입이 벌어진 표정 단서를 가리키며 짧은 안부 묻기를 연습해 보세요."
                    )
            );
            case NEUTRAL -> List.of(
                    new DraftPreset(
                            npc + "와 차분하게 차례를 기다려요",
                            place + "에서 " + npc + "가 순서가 올 때까지 편안한 얼굴로 기다리고 있는 상황입니다.",
                            "차례 기다리기",
                            new FirstTurnPreview(
                                    "조금만 기다리면 곧 우리 차례가 올 거야.",
                                    List.of(
                                            new PreviewChoice("응, 나도 여기서 같이 기다릴게", true),
                                            new PreviewChoice("지금 당장 먼저 할래", false),
                                            new PreviewChoice("잘 모르겠어", false)
                                    )
                            ),
                            "기다리는 동안 타이머나 손가락 세기 같은 시각 단서를 함께 사용하면 도움이 됩니다."
                    ),
                    new DraftPreset(
                            npc + "에게 정중하게 부탁해요",
                            place + "에서 " + npc + "가 조용히 무언가를 준비할 때 차분하게 말을 건네는 상황입니다.",
                            "부탁·거절하기",
                            new FirstTurnPreview(
                                    "잠깐만, 나 지금 이거 정리하고 있어.",
                                    List.of(
                                            new PreviewChoice("다 끝나면 나도 빌려줄래?", true),
                                            new PreviewChoice("빨리 나한테 줘", false),
                                            new PreviewChoice("잘 모르겠어", false)
                                    )
                            ),
                            "상대가 바쁠 때 차분한 어조로 기다리거나 요청하는 한 문장을 따라 말해 보세요."
                    )
            );
            case HAPPY -> List.of(
                    new DraftPreset(
                            npc + "가 기쁜 소식을 전해요",
                            place + "에서 " + npc + "가 기대하던 일이 잘 풀려서 환하게 웃고 있는 상황입니다.",
                            "감정 공감",
                            new FirstTurnPreview(
                                    "오늘 내가 정말 기다리던 일이 성공했어!",
                                    List.of(
                                            new PreviewChoice("우와 잘됐다, 축하해!", true),
                                            new PreviewChoice("난 관심 없어", false),
                                            new PreviewChoice("잘 모르겠어", false)
                                    )
                            ),
                            "기쁜 마음을 함께 축하한 뒤 ‘어떤 점이 제일 좋았어?’처럼 짧은 질문을 붙여 보세요."
                    ),
                    new DraftPreset(
                            npc + "와 즐거운 시간을 나눠요",
                            place + "에서 " + npc + "가 좋아하는 것을 발견해 함께 나누고 싶어 하는 상황입니다.",
                            "감정 알아차리기",
                            new FirstTurnPreview(
                                    "여기 봐, 내가 제일 좋아하는 걸 찾았어!",
                                    List.of(
                                            new PreviewChoice("정말 좋아 보인다, 같이 볼까?", true),
                                            new PreviewChoice("저리 가", false),
                                            new PreviewChoice("잘 모르겠어", false)
                                    )
                            ),
                            "입꼬리가 올라간 표정과 밝은 목소리를 연결해 기쁨을 알아차리게 도와주세요."
                    )
            );
        };

        for (DraftPreset candidate : pool) {
            if (!excluded.contains(candidate.title())) {
                return candidate;
            }
        }
        return pool.get(0);
    }

    private static FirstTurnPreview defaultPreview(PlaceCode placeCode, EmotionType emotion) {
        return pickPreset(placeCode, emotion, "", Set.of()).preview();
    }

    private static String defaultCoachingTip(EmotionType emotion) {
        return switch (emotion) {
            case HAPPY -> "함께 기뻐해 준 뒤 아이의 말 길이에 맞춰 짧은 질문을 하나 더해 보세요.";
            case SAD -> "정답을 바로 말하기보다 표정 단서를 하나만 짚고 5초 정도 기다려 주세요.";
            case ANGRY -> "감정이 격해질 때는 말하기 전 3초 숨을 고르는 연습을 함께 해 보세요.";
            case SURPRISED -> "눈과 입 모양 변화를 짚으며 ‘깜짝 놀랐구나’처럼 감정을 먼저 이름 붙여 주세요.";
            case NEUTRAL -> "차분한 말투와 기다림의 순서 규칙을 짧은 문장으로 먼저 시범 보여 주세요.";
        };
    }

    private static String resolvePreferredOrNormalizedSkill(String preferred, String generated, String fallback) {
        if (preferred != null && !preferred.isBlank()) {
            return clampText(preferred, 100);
        }
        if (generated != null && !generated.isBlank()) {
            String trimmed = generated.trim();
            for (String skill : STANDARD_SKILLS) {
                if (skill.equals(trimmed) || trimmed.contains(skill)) {
                    return skill;
                }
            }
            return clampText(trimmed, 100);
        }
        return fallback;
    }

    private static EmotionType inferEmotion(String text) {
        if (text.contains("슬프") || text.contains("속상") || text.contains("울") || text.contains("떨어")) {
            return EmotionType.SAD;
        }
        if (text.contains("화") || text.contains("새치기") || text.contains("짜증")) {
            return EmotionType.ANGRY;
        }
        if (text.contains("놀라") || text.contains("깜짝")) {
            return EmotionType.SURPRISED;
        }
        if (text.contains("거절") || text.contains("기다리") || text.contains("차례") || text.contains("쉬고")) {
            return EmotionType.NEUTRAL;
        }
        return EmotionType.HAPPY;
    }

    private static String inferSkill(EmotionType emotion, String text) {
        if (text.contains("거절") || text.contains("싫다") || text.contains("쉬고")) {
            return "정중한 거절";
        }
        if (text.contains("줄") || text.contains("순서") || text.contains("차례") || text.contains("기다리")) {
            return "차례 기다리기";
        }
        return switch (emotion) {
            case HAPPY -> "감정 공감";
            case SAD -> "위로하기";
            case ANGRY -> "함께 화내주기";
            case SURPRISED -> "놀람 반응하기";
            case NEUTRAL -> "정중한 거절";
        };
    }

    private static int inferDifficulty(String text) {
        if (text.contains("거절") || text.contains("이유") || text.contains("설명") || text.contains("양보")) {
            return 2;
        }
        return 1;
    }

    private static String buildCompactTitle(String text, EmotionType emotion) {
        String cleaned = text.replaceAll("\\s+", " ").trim();
        if (cleaned.length() <= 20) {
            return cleaned;
        }
        return switch (emotion) {
            case HAPPY -> "기쁜 마음 나누기 연습";
            case SAD -> "속상한 친구 위로 연습";
            case ANGRY -> "차례·규칙 속상함 나누기";
            case SURPRISED -> "깜짝 놀란 마음 살피기";
            case NEUTRAL -> "차분한 거절·기다리기 연습";
        };
    }

    private static String clampText(String value, int maxLen) {
        String trimmed = value == null ? "" : value.trim();
        return trimmed.length() <= maxLen ? trimmed : trimmed.substring(0, maxLen);
    }

    private static long elapsedMs(long startNanos) {
        return Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);
    }
}
