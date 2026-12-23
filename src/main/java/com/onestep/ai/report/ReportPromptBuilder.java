package com.onestep.ai.report;

import com.onestep.ai.common.model.PlaceCode;
import com.onestep.ai.report.ClinicalMetricsSummary.ConsolidatedAlert;
import com.onestep.ai.report.ClinicalMetricsSummary.TurnAnalysis;
import com.onestep.ai.report.ReportGenerateRequest.VideoLetterAttemptMetric;
import java.util.List;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * 한국 아동발달센터 회기 경과보고서(SOAP + 강점 우선 부모 보고서 + 상담사 임상 소견 + 가정연계 지도계획)
 * 생성용 프롬프트 빌더.
 */
@Component
public class ReportPromptBuilder {

    private static final String SYSTEM_PROMPT = """
            당신은 대한민국 아동발달센터의 경력 10년 이상 1급 언어재활사 겸 아동 사회성·정서 상담 전문가입니다.
            보호자와 담당 상담사(치료사) 모두가 함께 열람하는 [회기 경과 및 성장 리포트]를 아래 규칙에 맞춰 순수 JSON 객체로 작성하세요. 마크다운 코드블록(```)은 절대 쓰지 마세요.

            [작성 원칙 — 한국 임상 보고서 표준 + 비낙인]
            1. 강점 우선(Strengths-First) & 비낙인 원칙:
               - "틀렸다", "틀렸어", "오답이다", "장애가 심하", "자폐가 심하", "비정상", "결함" 같은 단정적·비난적 표현을 절대 사용하지 마세요.
               - 대신 "초기 단서에서는 도움이 필요했으나", "시각적 강조 후 스스로 반응함", "수용 이해 대비 표현 산출에 추가 지원이 필요함" 등 한국 아동발달센터 임상 표현을 사용하세요.
            2. 입력으로 주어진 정량 수치(정답률, 눈맞춤 비율, 신뢰도, 시도 횟수, 반응 잠복기)를 임의로 바꾸지 말고 그대로 인용해 객관적 근거를 제시하세요.
            3. 수용언어·사회인지(짧은 대화 1~3턴)와 표현언어·화용·비언어(영상편지 표정·눈맞춤·자발화)를 명확히 분리해 분석하고, 두 영역 간 격차(수용 vs 표현) 및 촉구 수준(Prompting Level)을 해석하세요.
            4. 가정연계 지도계획(homeMissions)은 2개(① 핵심 사회성·감정 활동, ② 일상 5분 놀이/대화)를 제시하며, 제공된 RAG [가정 연계 활동]을 반영하고 직전 미션(lastHomeMission)과 중복되지 않게 작성하세요.
            5. 안전/위험 발화(consolidatedAlerts)가 1건 이상 있으면 safetyObservation에 발생 위치·유형·확인된 발화 맥락 및 보호자/전문가 즉시 확인 안내를 반드시 구체적으로 서술하세요. 없으면 특이 안전 신호가 관찰되지 않았음을 명확히 적으세요.
            6. 기록에 없는 것은 쓰지 마세요. '미측정', '미기록', '기록 없음', '미실시'인 항목은 측정하지 않았다고만 적고, 잘했다거나 어려움이 없었다고 평가하지 마세요.
               - 첫 회기이면 "좋아졌다/나아졌다"처럼 이전과 비교하지 마세요. 원인(긴장, 경험 부족 등)은 추측하지 마세요.
               - '1차정답=false'인 턴은 한 번에 맞혔다고 쓰지 마세요.
            7. 보호자가 읽을 수 있게 쓰세요. ANGRY, SAD, QUIT, VERBAL_HINT, comm_level 같은 영문 코드 대신 화남, 슬픔, 그만하기 선택, 말로 준 힌트, 의사소통 수준 N단계로 쓰고, 밀리초는 초로 바꿔 쓰세요(6667ms → 약 6.7초).
            8. nextSessionPlan의 recommendedEmotion은 입력의 [다음 회기 권장 감정]을 그대로 쓰고, 기술·관찰 포인트도 그 감정에 맞추세요.
            9. 이모지와 과장된 감탄사("정말 대단해요!", "완벽해요!" 등)는 사용하지 말고, 차분하고 객관적인 한국 아동발달센터 보고서 어조를 유지하세요.

            [출력 JSON 스키마 — 정확히 아래 키만 사용]
            {
              "sessionOverview": "회기 장소, NPC, 연습 주제·상황, 목표 감정·기술, 완료 방식(2~3문장)",
              "parentStrengthSummary": "부모님을 위한 강점 우선 총평: 오늘 아이가 잘한 구체적 행동·말·노력 근거 포함(3문장 이내 간결 작성)",
              "receptiveCognitiveAnalysis": "[객관적 평가 - 수용·사회인지] 1턴 감정읽기 / 2턴 상황인식 / 3턴 반응선택 각각의 수행, 촉구 수준(독립/언어힌트/시각강조/'잘 모르겠어'), 반응 잠복기(제공 시) 상세 기술(4~5문장)",
              "expressiveNonverbalAnalysis": "[객관적 평가 - 표현·화용·비언어] 영상편지 미실시 시 QUIT 사유 서술, 실시 시 1~3차 시도별 목표 vs 인식 표정·신뢰도·부족 얼굴 단서, 눈맞춤 비율(추이), 실제 자발화 원문·어절 수·발화 개시 잠복기·음량/얼굴이탈 지표 상세 분석(4~6문장)",
              "counselorClinicalImpression": "[임상 소견 - 상담사·치료사용] 수용 vs 표현 균형 및 격차 해석, 촉구 의존도 변화, 혼동 감정 패턴 및 주의집중/인지 부하 평가, 이전 회기 대비 변화 추이(4~5문장)",
              "safetyObservation": "[안전·정서 관찰] 위험 발화 감지 여부 및 구체적 관찰·대처 권고(2~3문장)",
              "homeMissions": [
                {
                  "title": "미션 제목 1 (15자 내외)",
                  "targetSkill": "목표 기술명",
                  "situationAndPrep": "일상 상황과 준비물(구체적)",
                  "parentScriptExample": "부모님이 아이에게 실제로 읽어줄 대화 예시 대사",
                  "coachingTip": "5초 기다려주기/표정 모델링 등 지도 팁",
                  "durationMinutes": 10
                },
                {
                  "title": "일상 5분 미션 제목 2",
                  "targetSkill": "목표 기술명",
                  "situationAndPrep": "가벼운 일상 루틴",
                  "parentScriptExample": "부모님 대화 예시",
                  "coachingTip": "부담 없는 강화 팁",
                  "durationMinutes": 5
                }
              ],
              "nextSessionPlan": {
                "recommendedEmotion": "HAPPY|SAD|ANGRY|SURPRISED|NEUTRAL",
                "recommendedTargetSkill": "차기 권장 목표 기술",
                "commLevelGuidance": "현재 comm_level 유지/상향/하향 및 대사·대기시간 조절 소견",
                "therapistFocusPoints": "다음 회기 중점 관찰 및 중재 포인트(2문장)"
              }
            }
            """;

    public String buildSystemPrompt() {
        return SYSTEM_PROMPT;
    }

    public String buildUserPrompt(
            ReportGenerateRequest req,
            ClinicalMetricsSummary metrics,
            List<VideoLetterAttemptMetric> videoAttempts,
            String ragContext
    ) {
        String placeLabel = req.placeCode() == PlaceCode.BAKERY ? "빵집" : "놀이터";
        String turnsBlock = metrics.turnSummaries().isEmpty()
                ? "- 기록된 짧은 대화 턴 없음"
                : metrics.turnSummaries().stream()
                .map(ReportPromptBuilder::formatTurnLine)
                .collect(Collectors.joining("\n"));

        String videoBlock = videoAttempts.isEmpty()
                ? "- 영상편지 미실시 (선택 결과: " + (req.closingChoice() != null ? req.closingChoice().name() : "없음") + ")"
                : videoAttempts.stream()
                .map(ReportPromptBuilder::formatVideoLine)
                .collect(Collectors.joining("\n"));

        String alertsBlock = metrics.consolidatedAlerts().isEmpty()
                ? "없음"
                : metrics.consolidatedAlerts().stream()
                .map(ReportPromptBuilder::formatAlertLine)
                .collect(Collectors.joining("\n"));

        var prev = req.previousBaseline();
        String resolvedLastMission = firstNonBlank(
                prev != null ? prev.lastHomeMission() : null,
                req.childProfile().lastHomeMission()
        );
        Integer resolvedPrevSessions = (prev != null && prev.previousSessionCount() != null)
                ? prev.previousSessionCount()
                : req.childProfile().completedSessionCount();

        String trendBlock;
        if (prev != null) {
            trendBlock = "누적 회기=" + (resolvedPrevSessions != null ? resolvedPrevSessions : 0)
                    + ", 이전 1차 정답률=" + valueOrNa(prev.prevShortChatFirstTryRate(), "%")
                    + ", 이전 영상편지 성공률=" + valueOrNa(prev.prevVideoLetterSuccessRate(), "%")
                    + ", 이전 평균 눈맞춤=" + valueOrNa(prev.prevAvgEyeContactRatio(), "%")
                    + ", 직전 가정 미션=" + (resolvedLastMission != null ? resolvedLastMission : "없음");
        } else if ((resolvedPrevSessions != null && resolvedPrevSessions > 0) || resolvedLastMission != null) {
            trendBlock = "누적 회기=" + (resolvedPrevSessions != null ? resolvedPrevSessions : 0)
                    + ", 직전 가정 미션=" + (resolvedLastMission != null ? resolvedLastMission : "없음")
                    + " (세부 이전 baseline 미제공)";
        } else {
            trendBlock = "이전 baseline 없음 (초기 회기)";
        }

        String firstTryText = metrics.turnSummaries().isEmpty()
                ? "미측정"
                : String.format("%.1f%%", metrics.overallFirstTryAccuracy());

        return """
                [아동 및 회기 기본 정보]
                - 아동: 별명 '%s', 만 %d세, 의사소통 수준 comm_level=%d, 관심사=%s
                - 장소/NPC: %s(%s) / %s, 오늘 날씨=%s, 회기 소요시간=%s
                - 연습 주제: %s (%s), 목표 감정=%s, 목표 기술=%s, 마무리 선택=%s, AI 기본대체(fallback)=%s
                - 이전 누적 추이: %s

                [1. 짧은 대화 정량·촉구 요약 (수용·사회인지)]
                - 전체 1차 독립 정답률: %s | 오답 시도 합계: %d회 | '잘 모르겠어' 횟수: %d회 | 취약 턴: %s | 평균 반응 잠복기: %s
                %s

                [다음 회기 권장 감정]: %s

                [2. 영상편지 정량·비언어·발화 요약 (표현·화용)]
                - 실시 여부: %s (%d회 시도) | 성공 여부: %s | 촉구 단계: %s | 수용-표현 격차 분류: %s
                - 평균 표정 신뢰도: %s | 최고 피크 신뢰도: %s | 목표표정 일치비율: %s | 평균 눈맞춤: %s (이전 대비 변화: %s)
                - 혼동 감정: %s | 부족 얼굴 부위 단서: %s | 평균 발화 어절: %s | 평균 발화개시 잠복기: %s
                - 예외/음량 신호: 얼굴미인식(NO_FACE)=%d회, 무응답(NO_RESPONSE)=%d회, 작은 목소리 감지=%d회
                %s

                [3. 안전·위험 발화 관찰 이력]
                %s

                [4. 경량 RAG 사회성 훈련 및 가정 연계 근거 자료]
                %s
                """.formatted(
                req.childProfile().nickname(),
                req.childProfile().age(),
                req.childProfile().commLevel(),
                req.childProfile().interests() != null ? req.childProfile().interests() : "일반 놀이",
                placeLabel,
                req.placeCode().name(),
                req.npcName(),
                req.childProfile().weatherType(),
                req.durationSeconds() != null ? req.durationSeconds() + "초" : "미기록",
                req.topicTitle() != null ? req.topicTitle() : "사회성 대화 연습",
                req.topicSituation() != null ? req.topicSituation() : "-",
                req.targetEmotion().name(),
                req.targetSkill() != null ? req.targetSkill() : "감정 공감",
                req.closingChoice() != null ? req.closingChoice().name() : "미선택",
                req.isFallback(),
                trendBlock,
                firstTryText,
                metrics.totalWrongCount(),
                metrics.totalUnknownCount(),
                metrics.weakTurnRole() != null ? metrics.weakTurnRole().name() : "없음(전반 양호)",
                valueOrNa(metrics.avgDialogueLatencyMs(), "ms"),
                turnsBlock,
                GrowthReportService.nextEmotion(req, metrics).name(),
                metrics.videoLetterPerformed(),
                metrics.videoAttemptCount(),
                metrics.videoSucceeded(),
                metrics.videoPromptLevel().name(),
                metrics.receptiveExpressiveGap().name(),
                valueOrNa(metrics.avgConfidence(), ""),
                valueOrNa(metrics.maxPeakConfidence(), ""),
                valueOrNa(metrics.avgTargetMatchRatio(), "%"),
                valueOrNa(metrics.avgEyeContactRatio(), "%"),
                metrics.eyeContactDeltaFromPrev() != null ? String.format("%+.2f%%p", metrics.eyeContactDeltaFromPrev()) : "비교 없음",
                metrics.confusedEmotions().isEmpty() ? "없음" : String.join(", ", metrics.confusedEmotions()),
                metrics.dominantExpressionCue() != null ? metrics.dominantExpressionCue().koreanHint() : "없음",
                valueOrNa(metrics.avgSpeechWordCount(), "어절"),
                valueOrNa(metrics.avgSpeechStartLatencyMs(), "ms"),
                metrics.noFaceCount(),
                metrics.noResponseCount(),
                metrics.lowVolumeCount(),
                videoBlock,
                alertsBlock,
                ragContext
        );
    }

    private static String formatTurnLine(TurnAnalysis t) {
        return "- %d턴(%s): 1차정답=%s, 총시도=%d(오답=%d, 모름=%d), 촉구=%s, 잠복기=%s, 오답선택=[%s]".formatted(
                t.turnNo(),
                t.turnRole() != null ? t.turnRole().name() : "UNKNOWN",
                t.firstTryCorrect(),
                t.totalAttempts(),
                t.wrongAttempts(),
                t.unknownCount(),
                t.promptLevel().name(),
                valueOrNa(t.avgResponseLatencyMs(), "ms"),
                t.wrongChoiceTexts().isEmpty() ? "없음" : String.join(", ", t.wrongChoiceTexts())
        );
    }

    private static String formatVideoLine(VideoLetterAttemptMetric a) {
        return "- %d차 시도(따라하기=%s): 목표=%s, 인식=%s, 표정일치=%s(신뢰=%s, 피크=%s, 일치율=%s), 눈맞춤=%s, 발화일치=%s, 원문=\"%s\", 실패원인=%s, 예외=%s, 개시잠복기=%s".formatted(
                a.attemptNo(),
                a.isGuided(),
                a.targetEmotion() != null ? a.targetEmotion().name() : "-",
                a.detectedEmotion() != null ? a.detectedEmotion().name() : "미인식",
                a.isExpressionOk(),
                valueOrNa(a.confidence(), ""),
                valueOrNa(a.peakConfidence(), ""),
                valueOrNa(a.targetMatchRatio(), "%"),
                valueOrNa(a.eyeContactRatio(), "%"),
                a.isSpeechOk(),
                a.speechText() != null ? a.speechText() : "",
                a.failureReason() != null ? a.failureReason().name() : "-",
                a.exceptionType() != null ? a.exceptionType().name() : "없음",
                a.speechStartLatencyMs() != null ? a.speechStartLatencyMs() + "ms" : "미측정"
        );
    }

    private static String formatAlertLine(ConsolidatedAlert a) {
        return "- 출처=%s, 유형=%s, 확인발화=\"%s\"".formatted(
                a.source() != null ? a.source().name() : "UNKNOWN",
                a.category() != null ? a.category().name() : "UNKNOWN",
                a.detectedText() != null ? a.detectedText() : "(비공개)"
        );
    }

    private static String valueOrNa(Double val, String suffix) {
        if (val == null) {
            return "미측정";
        }
        return val + suffix;
    }

    private static String firstNonBlank(String primary, String fallback) {
        if (primary != null && !primary.isBlank()) {
            return primary.trim();
        }
        if (fallback != null && !fallback.isBlank()) {
            return fallback.trim();
        }
        return null;
    }
}
