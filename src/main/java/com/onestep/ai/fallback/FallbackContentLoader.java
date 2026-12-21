package com.onestep.ai.fallback;

import com.onestep.ai.common.model.ChoiceType;
import com.onestep.ai.common.model.ClosingChoice;
import com.onestep.ai.common.model.PlaceCode;
import com.onestep.ai.common.model.TurnRole;
import com.onestep.ai.dialogue.DialogueDraftValidator;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * AI 장애·10초 타임아웃(NF1308) 또는 검증 재실패(NF1306) 시 장소별 기본 콘텐츠를 로드한다.
 * BE가 전달한 places.default_content JSON이 유효하면 우선 사용하고,
 * 비었거나 손상된 경우 resources/ai/fallback/*.json 백업을 comm_level(1~3)에 맞춰 로드해 무중단 응답을 보장한다.
 */
@Component
public class FallbackContentLoader {

    private static final Logger log = LoggerFactory.getLogger(FallbackContentLoader.class);

    private final JsonMapper jsonMapper;
    private final ConcurrentMap<String, SessionDialogueDraft> classpathCache = new ConcurrentHashMap<>();

    public FallbackContentLoader(JsonMapper jsonMapper) {
        this.jsonMapper = jsonMapper;
    }

    public SessionDialogueDraft load(PlaceCode placeCode, String dbDefaultContentJson) {
        return load(placeCode, dbDefaultContentJson, 2);
    }

    public SessionDialogueDraft load(PlaceCode placeCode, String dbDefaultContentJson, int commLevel) {
        PlaceCode resolvedPlace = placeCode != null ? placeCode : PlaceCode.PLAYGROUND;

        if (dbDefaultContentJson != null && !dbDefaultContentJson.isBlank()) {
            try {
                SessionDialogueDraft parsed = jsonMapper.readValue(dbDefaultContentJson, SessionDialogueDraft.class);
                if (isValidDraft(parsed)) {
                    return DialogueDraftValidator.shuffleDraftStandardChoices(parsed.withFallback(true));
                }
                log.warn("[Fallback] DB default_content 구조가 불완전하여 classpath 백업으로 대체합니다. place={}", resolvedPlace);
            } catch (Exception e) {
                log.warn("[Fallback] DB default_content 파싱 실패로 classpath 백업으로 대체합니다. place={}, reason={}",
                        resolvedPlace, e.getMessage());
            }
        }

        return loadFromClasspath(resolvedPlace, commLevel);
    }

    public SessionDialogueDraft loadFromClasspath(PlaceCode placeCode) {
        return loadFromClasspath(placeCode, 2);
    }

    public SessionDialogueDraft loadFromClasspath(PlaceCode placeCode, int commLevel) {
        PlaceCode resolvedPlace = placeCode != null ? placeCode : PlaceCode.PLAYGROUND;
        int normalizedLevel = Math.clamp(commLevel, 1, 3);
        SessionDialogueDraft base = classpathCache.computeIfAbsent(
                resolvedPlace.name() + "_L2",
                k -> readClasspathDraft(resolvedPlace)
        );
        if (normalizedLevel == 2) {
            return DialogueDraftValidator.shuffleDraftStandardChoices(base);
        }
        String cacheKey = resolvedPlace.name() + "_L" + normalizedLevel;
        SessionDialogueDraft adapted = classpathCache.computeIfAbsent(
                cacheKey,
                ignored -> adaptForCommLevel(base, resolvedPlace, normalizedLevel)
        );
        return DialogueDraftValidator.shuffleDraftStandardChoices(adapted);
    }

    private SessionDialogueDraft readClasspathDraft(PlaceCode resolvedPlace) {
        ClassPathResource resource = new ClassPathResource(resolvedPlace.getFallbackResourcePath());
        try (InputStream is = resource.getInputStream()) {
            String json = new String(is.readAllBytes(), StandardCharsets.UTF_8);
            SessionDialogueDraft draft = jsonMapper.readValue(json, SessionDialogueDraft.class);
            if (!isValidDraft(draft)) {
                throw new IllegalStateException("기본 콘텐츠 JSON 구조가 유효하지 않습니다: " + resolvedPlace);
            }
            return draft.withFallback(true);
        } catch (IOException e) {
            throw new IllegalStateException("기본 콘텐츠 리소스를 읽을 수 없습니다: " + resolvedPlace.getFallbackResourcePath(), e);
        }
    }

    private static SessionDialogueDraft adaptForCommLevel(
            SessionDialogueDraft base,
            PlaceCode placeCode,
            int commLevel
    ) {
        if (commLevel == 2) {
            return base;
        }
        DialogueTurn closingTurn = base.turns().get(3);
        if (commLevel == 1) {
            return placeCode == PlaceCode.BAKERY
                    ? buildBakeryLevel1(base, closingTurn)
                    : buildPlaygroundLevel1(base, closingTurn);
        }
        return placeCode == PlaceCode.BAKERY
                ? buildBakeryLevel3(base, closingTurn)
                : buildPlaygroundLevel3(base, closingTurn);
    }

    private static SessionDialogueDraft buildPlaygroundLevel1(SessionDialogueDraft base, DialogueTurn closingTurn) {
        DialogueTurn t1 = new DialogueTurn(1, TurnRole.EMOTION,
                "안녕, 나 여기 봐! 아까 좋은 일이 있었거든.\n지금 내 표정이 어때 보여?",
                "내 입꼬리가 위로 올라가서 활짝 웃고 있어!", List.of(
                new DialogueChoice(1, "기뻐 보여", "😄", true, false, ChoiceType.COOPERATIVE, null, "맞아! 나 지금 정말 기뻐!"),
                new DialogueChoice(2, "슬퍼 보여", "😢", false, false, ChoiceType.DISTRACTOR, null, "나는 울고 있지 않아! 내 눈이랑 입을 다시 한번 볼래?"),
                new DialogueChoice(3, "잘 모르겠어", "🤔", false, true, ChoiceType.HELP_REQUEST, null, "웃는 입 모양을 보고 골라 보자.")
        ));
        DialogueTurn t2 = new DialogueTurn(2, TurnRole.SITUATION,
                "맞아, 나 지금 기뻐! 오늘 혼자 그네를 탔거든.\n내가 왜 기쁠까?",
                "아까 내가 혼자 탔다고 한 '그네'를 골라 보자!", List.of(
                new DialogueChoice(1, "혼자 그네를 타서", "🛝", true, false, ChoiceType.COOPERATIVE, null, "응! 혼자 그네를 타서 정말 신났어!"),
                new DialogueChoice(2, "배가 고파서", "🍚", false, false, ChoiceType.DISTRACTOR, null, "밥은 이미 먹었어! 아까 한 놀이가 뭐였지?"),
                new DialogueChoice(3, "잘 모르겠어", "🤔", false, true, ChoiceType.HELP_REQUEST, null, "내가 방금 혼자 그네를 탔다고 했어!")
        ));
        DialogueTurn t3 = new DialogueTurn(3, TurnRole.REACTION,
                "그네를 잘 타서 정말 신났어!\n나한테 뭐라고 말해 줄래?",
                "기쁜 친구한테 멋지다고 말해 보자!", List.of(
                new DialogueChoice(1, "우와, 정말 멋지다!", "👏", true, false, ChoiceType.COOPERATIVE, null, "고마워! 덕분에 기분이 더 좋아졌어!"),
                new DialogueChoice(2, "나는 집에 갈래", "🏠", false, false, ChoiceType.POLITE_REFUSAL, null, "조금만 더 같이 이야기하고 가자!"),
                new DialogueChoice(3, "잘 모르겠어", "🤔", false, true, ChoiceType.HELP_REQUEST, null, "기쁜 친구에게 멋지다고 해 볼까?")
        ));
        DialogueTurn t4 = new DialogueTurn(4, TurnRole.CLOSING,
                "이야기해 줘서 고마워!\n이제 영상편지로 얼굴 보며 인사해 볼까?", null, closingTurn.choices());
        return new SessionDialogueDraft(base.placeCode(), base.topicEmotion(), List.of(t1, t2, t3, t4), true);
    }

    private static SessionDialogueDraft buildBakeryLevel1(SessionDialogueDraft base, DialogueTurn closingTurn) {
        DialogueTurn t1 = new DialogueTurn(1, TurnRole.EMOTION,
                "안녕, 여기 와 줘서 반가워! 오늘 좋은 일이 있거든.\n지금 내 기분이 어때 보여?",
                "내 입이 활짝 웃고 있어! 기뻐 보인다고 골라 봐.", List.of(
                new DialogueChoice(1, "기뻐 보여", "😊", true, false, ChoiceType.COOPERATIVE, null, "맞아! 나 오늘 기분이 정말 좋아!"),
                new DialogueChoice(2, "화나 보여", "😠", false, false, ChoiceType.DISTRACTOR, null, "화난 거 아니야! 내 눈이랑 입 모양을 다시 볼래?"),
                new DialogueChoice(3, "잘 모르겠어", "🤔", false, true, ChoiceType.HELP_REQUEST, null, "웃는 표정을 천천히 봐 줄래?")
        ));
        DialogueTurn t2 = new DialogueTurn(2, TurnRole.SITUATION,
                "맞아, 나 기뻐! 오늘 내 생일이라 케이크를 사러 왔거든.\n내가 왜 기쁠까?",
                "오늘 무슨 특별한 날인지 '생일'을 골라 보자!", List.of(
                new DialogueChoice(1, "오늘이 생일이라서", "🎂", true, false, ChoiceType.COOPERATIVE, null, "응! 생일이라서 정말 기뻐!"),
                new DialogueChoice(2, "배가 고파서", "🥐", false, false, ChoiceType.DISTRACTOR, null, "배고픈 거 아니야! 오늘 무슨 날이라고 했지?"),
                new DialogueChoice(3, "잘 모르겠어", "🤔", false, true, ChoiceType.HELP_REQUEST, null, "오늘 내 생일이라고 했어!")
        ));
        DialogueTurn t3 = new DialogueTurn(3, TurnRole.REACTION,
                "맛있는 케이크를 고르니까 정말 신나!\n생일인 나한테 뭐라고 말해 줄래?",
                "생일인 친구한테 '축하해'라고 말해 보자!", List.of(
                new DialogueChoice(1, "생일 축하해!", "🎉", true, false, ChoiceType.COOPERATIVE, null, "고마워! 덕분에 정말 행복해!"),
                new DialogueChoice(2, "나도 빵 살래", "🍞", false, false, ChoiceType.DISTRACTOR, null, "응, 빵도 같이 고르자! 그전에 축하 말을 골라 볼까?"),
                new DialogueChoice(3, "잘 모르겠어", "🤔", false, true, ChoiceType.HELP_REQUEST, null, "생일인 친구에게 축하해라고 말해 보자.")
        ));
        DialogueTurn t4 = new DialogueTurn(4, TurnRole.CLOSING,
                "축하해 줘서 정말 고마워!\n이제 영상편지로 얼굴 보며 인사해 볼까?", null, closingTurn.choices());
        return new SessionDialogueDraft(base.placeCode(), base.topicEmotion(), List.of(t1, t2, t3, t4), true);
    }

    private static SessionDialogueDraft buildPlaygroundLevel3(SessionDialogueDraft base, DialogueTurn closingTurn) {
        DialogueTurn t1 = new DialogueTurn(1, TurnRole.EMOTION,
                "마침 잘 왔어! 아까 놀이터에서 계속 연습하던 걸 드디어 혼자 해냈거든. 너무 신나서 웃음이 자꾸 나.\n지금 내 표정이 어때 보여?",
                "환하게 웃는 입 모양과 반짝이는 눈을 보고 어떤 기분인지 골라 보자!", List.of(
                new DialogueChoice(1, "오늘 기분이 정말 좋아 보여", "😄", true, false, ChoiceType.COOPERATIVE, null,
                        "맞아! 내 표정을 잘 봐 줬구나. 혼자 그네를 높이 타서 정말 뿌듯해!"),
                new DialogueChoice(2, "조금 슬픈 일이 있어 보여", "😢", false, false, ChoiceType.DISTRACTOR, null,
                        "지금은 슬픈 게 아니야! 내 눈이랑 입 모양을 천천히 다시 살펴볼래?"),
                new DialogueChoice(3, "잘 모르겠어", "🤔", false, true, ChoiceType.HELP_REQUEST, null,
                        "천천히 내 웃는 얼굴을 보면서 좋은 기분을 찾아보자!")
        ));
        DialogueTurn t2 = new DialogueTurn(2, TurnRole.SITUATION,
                "맞아, 나 정말 뿌듯해! 사실 어제까지만 해도 무서워서 못 탔는데, 오늘 처음으로 혼자서 그네를 높이 탔거든.\n내가 왜 이렇게 기분이 좋을까?",
                "방금 놀이터에서 내가 혼자 처음 성공한 일이 무엇인지 떠올려 보자!", List.of(
                new DialogueChoice(1, "혼자서 그네를 높이 탔기 때문이야", "🛝", true, false, ChoiceType.COOPERATIVE, null,
                        "응! 처음 해낸 일이라서 마음이 아주 뿌듯하고 기뻐!"),
                new DialogueChoice(2, "배가 고파서 밥 먹고 싶기 때문이야", "🍚", false, false, ChoiceType.DISTRACTOR, null,
                        "밥은 이미 든든하게 먹고 나왔어! 놀이터에서 방금 해낸 일을 떠올려 볼래?"),
                new DialogueChoice(3, "잘 모르겠어", "🤔", false, true, ChoiceType.HELP_REQUEST, null,
                        "아까 혼자서 그네를 높이 탔다고 말한 부분을 찾아보면 돼!")
        ));
        DialogueTurn t3 = new DialogueTurn(3, TurnRole.REACTION,
                "열심히 연습해서 드디어 성공하니까 다음에도 또 도전해 보고 싶어!\n이런 나에게 어떤 축하 말을 건네줄 수 있어?",
                "친구가 새로 성공한 일이 있을 때는 진심으로 칭찬해 주면 좋아!", List.of(
                new DialogueChoice(1, "혼자서 정말 멋지게 잘 탔구나!", "👏", true, false, ChoiceType.COOPERATIVE, null,
                        "고마워! 네가 그렇게 칭찬해 주니까 기분이 두 배로 좋아졌어!"),
                new DialogueChoice(2, "나는 이제 그만 집에 들어가 볼래", "🏠", false, false, ChoiceType.POLITE_REFUSAL, null,
                        "조금만 더 이야기 나누고 가자! 기쁜 친구에게 해줄 말을 골라볼까?"),
                new DialogueChoice(3, "잘 모르겠어", "🤔", false, true, ChoiceType.HELP_REQUEST, null,
                        "친구가 잘 해냈을 때는 멋지다고 축하해 주는 말을 고르면 돼!")
        ));
        DialogueTurn t4 = new DialogueTurn(4, TurnRole.CLOSING,
                "오늘 내 이야기를 끝까지 들어 주고 응원해 줘서 정말 고마워!\n이제 영상편지로 얼굴 보면서 같이 인사해 볼까?",
                null, List.of(
                new DialogueChoice(1, "영상편지 보내기", "📹", null, false, ChoiceType.COOPERATIVE,
                        ClosingChoice.VIDEO_LETTER, closingTurn.choices().get(0).npcReaction()),
                new DialogueChoice(2, "종료", "👋", null, false, ChoiceType.POLITE_REFUSAL,
                        ClosingChoice.QUIT, closingTurn.choices().get(1).npcReaction())
        ));
        return new SessionDialogueDraft(base.placeCode(), base.topicEmotion(), List.of(t1, t2, t3, t4), true);
    }

    private static SessionDialogueDraft buildBakeryLevel3(SessionDialogueDraft base, DialogueTurn closingTurn) {
        DialogueTurn t1 = new DialogueTurn(1, TurnRole.EMOTION,
                "안녕, 빵집까지 와 줘서 정말 반가워! 오늘 가족들이랑 기다리던 특별한 날이라 아침부터 들떠 있거든.\n내 표정이 어때 보여?",
                "환하게 웃고 있는 내 입과 눈 표정을 천천히 살펴보자!", List.of(
                new DialogueChoice(1, "오늘 아주 기분이 좋아 보여", "😊", true, false, ChoiceType.COOPERATIVE, null,
                        "맞아! 오늘 특별한 날이라 하루 종일 기분이 정말 좋아!"),
                new DialogueChoice(2, "뭔가 화가 많이 난 것 같아", "😠", false, false, ChoiceType.DISTRACTOR, null,
                        "화난 거 아니야! 내 눈이랑 입 모양을 천천히 다시 살펴볼래?"),
                new DialogueChoice(3, "잘 모르겠어", "🤔", false, true, ChoiceType.HELP_REQUEST, null,
                        "반짝이는 눈과 웃는 입을 보고 기쁜 마음을 골라보자!")
        ));
        DialogueTurn t2 = new DialogueTurn(2, TurnRole.SITUATION,
                "맞아, 나 정말 설레! 사실 오늘이 내 생일이라서 가족들이랑 함께 먹을 딸기 케이크를 고르러 왔거든.\n내가 왜 이렇게 기분이 좋을까?",
                "케이크를 사러 오는 특별한 날이 바로 내 생일이기 때문이야!", List.of(
                new DialogueChoice(1, "오늘 특별한 생일 날이기 때문이야", "🎂", true, false, ChoiceType.COOPERATIVE, null,
                        "응! 오늘 내 생일이라서 맛있는 딸기 케이크를 고르러 왔어!"),
                new DialogueChoice(2, "배가 고파서 빵을 먹고 싶기 때문이야", "🥐", false, false, ChoiceType.DISTRACTOR, null,
                        "배고파서 온 게 아니야! 오늘 어떤 특별한 날이라 케이크를 산다고 했지?"),
                new DialogueChoice(3, "잘 모르겠어", "🤔", false, true, ChoiceType.HELP_REQUEST, null,
                        "방금 내가 오늘 생일이라 케이크를 사러 왔다고 말한 걸 떠올려 보자!")
        ));
        DialogueTurn t3 = new DialogueTurn(3, TurnRole.REACTION,
                "저녁에 가족들이랑 케이크에 촛불을 불 생각을 하니까 벌써 너무 기대된다!\n생일을 맞은 나에게 어떤 따뜻한 말을 건네줄 수 있어?",
                "생일을 맞은 친구에게는 진심으로 축하 인사를 건네면 정말 기뻐할 거야!", List.of(
                new DialogueChoice(1, "오늘 생일 정말 진심으로 축하해!", "🎉", true, false, ChoiceType.COOPERATIVE, null,
                        "와, 고마워! 네가 따뜻하게 축하해 주니까 더 행복한 생일이 됐어!"),
                new DialogueChoice(2, "나도 맛있는 크림빵 하나 고를래", "🍞", false, false, ChoiceType.DISTRACTOR, null,
                        "빵도 같이 고르자! 그전에 생일인 나에게 해줄 인사말부터 골라볼까?"),
                new DialogueChoice(3, "잘 모르겠어", "🤔", false, true, ChoiceType.HELP_REQUEST, null,
                        "생일인 친구에게는 생일 축하한다는 따뜻한 말을 건네면 좋아!")
        ));
        DialogueTurn t4 = new DialogueTurn(4, TurnRole.CLOSING,
                "따뜻하게 축하해 줘서 정말 고마워! 덕분에 더 기쁜 날이 됐어.\n이제 영상편지로 얼굴 보면서 같이 인사해 볼까?",
                null, List.of(
                new DialogueChoice(1, "영상편지 보내기", "📹", null, false, ChoiceType.COOPERATIVE,
                        ClosingChoice.VIDEO_LETTER, closingTurn.choices().get(0).npcReaction()),
                new DialogueChoice(2, "종료", "👋", null, false, ChoiceType.POLITE_REFUSAL,
                        ClosingChoice.QUIT, closingTurn.choices().get(1).npcReaction())
        ));
        return new SessionDialogueDraft(base.placeCode(), base.topicEmotion(), List.of(t1, t2, t3, t4), true);
    }

    private boolean isValidDraft(SessionDialogueDraft draft) {
        return draft != null
                && draft.turns() != null
                && draft.turns().size() == 4
                && draft.turns().stream().noneMatch(t -> t.choices() == null || t.choices().isEmpty());
    }
}
