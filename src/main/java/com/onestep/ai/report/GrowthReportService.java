package com.onestep.ai.report;

import com.onestep.ai.client.AiExecutionResult;
import com.onestep.ai.client.AiResilientExecutor;
import com.onestep.ai.common.model.EmotionType;
import com.onestep.ai.common.model.PlaceCode;
import com.onestep.ai.common.model.ReportStatus;
import com.onestep.ai.common.model.TurnRole;
import com.onestep.ai.config.GmsAiProperties;
import com.onestep.ai.rag.LightweightRagSelector;
import com.onestep.ai.rag.RagDocumentInput;
import com.onestep.ai.report.ClinicalMetricsAnalyzer.AnalysisBundle;
import com.onestep.ai.report.ClinicalMetricsSummary.ConsolidatedAlert;
import com.onestep.ai.report.ClinicalMetricsSummary.ReceptiveExpressiveGap;
import com.onestep.ai.report.ClinicalMetricsSummary.TurnAnalysis;
import com.onestep.ai.report.ClinicalMetricsSummary.VideoPromptLevel;
import com.onestep.ai.report.GrowthReportDetail.AlertSnapshot;
import com.onestep.ai.report.GrowthReportDetail.AttemptSnapshot;
import com.onestep.ai.report.GrowthReportDetail.HomeMissionItem;
import com.onestep.ai.report.GrowthReportDetail.NextSessionPlan;
import com.onestep.ai.report.GrowthReportDetail.SessionClinicalSnapshot;
import com.onestep.ai.report.GrowthReportDetail.TurnSnapshot;
import java.util.ArrayList;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

/**
 * F1314 AI 성장 리포트 생성 서비스.
 * SQL 집계·영상편지 세부 이력·경량 RAG를 결합해 보호자·상담사용 한국 아동발달센터 보고서를 생성한다.
 */
@Service
public class GrowthReportService {

    private final GmsAiProperties properties;
    private final ChatModel reportModel;
    private final AiResilientExecutor resilientExecutor;
    private final ClinicalMetricsAnalyzer metricsAnalyzer;
    private final LightweightRagSelector ragSelector;
    private final ReportPromptBuilder promptBuilder;
    private final ReportResponseParser responseParser;
    private final ReportMarkdownFormatter formatter;

    public GrowthReportService(
            GmsAiProperties properties,
            @Qualifier("reportModel") ChatModel reportModel,
            AiResilientExecutor resilientExecutor,
            ClinicalMetricsAnalyzer metricsAnalyzer,
            LightweightRagSelector ragSelector,
            ReportPromptBuilder promptBuilder,
            ReportResponseParser responseParser,
            ReportMarkdownFormatter formatter
    ) {
        this.properties = properties;
        this.reportModel = reportModel;
        this.resilientExecutor = resilientExecutor;
        this.metricsAnalyzer = metricsAnalyzer;
        this.ragSelector = ragSelector;
        this.promptBuilder = promptBuilder;
        this.responseParser = responseParser;
        this.formatter = formatter;
    }

    public ReportGenerateResponse generate(ReportGenerateRequest request) {
        ReportGenerateRequest req = request != null
                ? request
                : new ReportGenerateRequest(
                null, null, null, null, null, null, null, null, null, null,
                false, null, null, null, null, null, null, null
        );

        long startNanos = System.nanoTime();
        AnalysisBundle bundle = metricsAnalyzer.analyze(req);
        ClinicalMetricsSummary metrics = bundle.metrics();

        String targetSkill = resolveTargetSkill(req);
        EmotionType weakestEmotion = req.childProfile().resolveWeakestEmotion();
        // 기술 이름만으로 자료를 못 찾을 때는 이번 회기의 감정을 따른다. 약한 감정은 자료를 보충할 때만 쓴다.
        EmotionType ragEmotion = weakestEmotion != null && ragSelector.knowsSkill(targetSkill)
                ? weakestEmotion
                : req.targetEmotion();
        List<RagDocumentInput> ragDocs = ragSelector.selectTopDocuments(
                req.ragDocuments(),
                req.placeCode(),
                targetSkill,
                ragEmotion,
                3
        );
        String ragContext = ragSelector.formatForPrompt(ragDocs);
        List<String> ragSources = ragDocs.stream()
                .map(RagDocumentInput::title)
                .filter(Objects::nonNull)
                .toList();

        GrowthReportDetail detail;
        boolean isFallback;
        boolean retryRecommended;
        long elapsedMs;

        // 관찰 기록이 하나도 없으면 모델이 지어낼 수밖에 없으므로 부르지 않는다.
        boolean nothingObserved = metrics.turnSummaries().isEmpty() && !metrics.videoLetterPerformed();
        if (nothingObserved || properties.mockEnabled() || !properties.isApiKeyConfigured()) {
            detail = buildDeterministicDetail(req, metrics, targetSkill, ragDocs);
            isFallback = false;
            retryRecommended = false;
            elapsedMs = elapsedMs(startNanos);
        } else {
            String sys = promptBuilder.buildSystemPrompt();
            String usr = promptBuilder.buildUserPrompt(req, metrics, bundle.resolvedVideoAttempts(), ragContext);
            AiExecutionResult<GrowthReportDetail> execResult = resilientExecutor.execute(
                    () -> callAndParse(sys, usr, req.targetEmotion(), targetSkill),
                    Objects::nonNull,
                    () -> buildDeterministicDetail(req, metrics, targetSkill, ragDocs),
                    Duration.ofSeconds(properties.reportTimeoutSeconds()),
                    1
            );
            detail = withoutUnmeasuredClaims(execResult.data(), req.childProfile().nickname(), metrics,
                    req.targetEmotion().koreanNoun());
            var prev = req.previousBaseline();
            boolean hasPreviousRecord = prev != null
                    && (prev.prevShortChatFirstTryRate() != null || prev.prevVideoLetterSuccessRate() != null
                    || prev.prevAvgEyeContactRatio() != null);
            boolean allAlone = !metrics.turnSummaries().isEmpty() && metrics.overallFirstTryAccuracy() >= 100.0
                    && metrics.videoPromptLevel() == ClinicalMetricsSummary.VideoPromptLevel.INDEPENDENT_1ST;
            detail = ReportClaimFilter.apply(detail, hasPreviousRecord, allAlone);
            isFallback = execResult.fallback();
            retryRecommended = execResult.fallback();
            elapsedMs = execResult.elapsedMs();
        }

        detail = detail.withClinicalSnapshot(buildClinicalSnapshot(req, metrics, bundle.resolvedVideoAttempts(), targetSkill));

        String summary = formatter.formatSummary(req, metrics, detail);
        String homeMission = formatter.formatHomeMission(detail);

        UpdatedLearningProfile baseProfile = bundle.initialProfileSnapshot();
        String newLastMission = !detail.homeMissions().isEmpty()
                ? detail.homeMissions().get(0).title()
                : baseProfile.lastHomeMission();
        UpdatedLearningProfile finalProfile = new UpdatedLearningProfile(
                baseProfile.completedSessionCount(),
                baseProfile.recentTopicIds(),
                baseProfile.recentEpisodeSummaries(),
                baseProfile.emotionStats(),
                baseProfile.confusedEmotionPairs(),
                baseProfile.weakTurnRole(),
                baseProfile.recentClosingChoices(),
                newLastMission
        );

        ReportStatus status = retryRecommended ? ReportStatus.FAILED : ReportStatus.DONE;

        return new ReportGenerateResponse(
                req.sessionId(),
                status,
                summary,
                homeMission,
                detail,
                finalProfile,
                ragDocs.size(),
                ragSources,
                properties.reportModel(),
                isFallback,
                retryRecommended,
                Math.max(elapsedMs, elapsedMs(startNanos))
        );
    }

    private GrowthReportDetail callAndParse(
            String sys,
            String usr,
            EmotionType targetEmotion,
            String targetSkill
    ) {
        String raw = reportModel
                .chat(SystemMessage.from(sys), UserMessage.from(usr))
                .aiMessage()
                .text();
        return responseParser.parseAndValidate(raw, targetEmotion, targetSkill)
                .orElseThrow(() -> new IllegalStateException("AI 성장 리포트 JSON 검증 실패"));
    }

    private GrowthReportDetail buildDeterministicDetail(
            ReportGenerateRequest req,
            ClinicalMetricsSummary m,
            String targetSkill,
            List<RagDocumentInput> ragDocs
    ) {
        String child = req.childProfile().nickname();
        String placeKo = req.placeCode() == PlaceCode.BAKERY ? "빵집" : "놀이터";
        String emotionKo = req.targetEmotion() != null ? req.targetEmotion().koreanNoun() : "기쁨";
        String topic = req.topicTitle() != null && !req.topicTitle().isBlank() ? req.topicTitle() : "사회성 연습";

        String overview = "%s 아동(만 %d세, 의사소통 수준 %d단계)이 %s에서 '%s(%s)' NPC와 '%s' 주제로 %s(%s) 기술을 연습했습니다."
                .formatted(child, req.childProfile().age(), req.childProfile().commLevel(),
                        placeKo, req.npcName(), emotionKo, topic, emotionKo, targetSkill);

        String strength;
        if (m.turnSummaries().isEmpty()) {
            strength = m.videoSucceeded()
                    ? "%s 아동은 영상편지에서 목표 표정과 공감 표현을 끝까지 완성해 훌륭한 상호작용 동기를 보였습니다.".formatted(child)
                    : "%s 아동은 오늘 연습을 시작했지만 첫 질문에 답하기 전에 마쳤습니다. 이번 기록만으로는 강점을 말씀드리기 어려워, 다음 연습에서 이어서 살펴보겠습니다.".formatted(child);
        } else if (m.overallFirstTryAccuracy() >= 66.0) {
            strength = "%s 아동은 대화 상황을 차분히 살펴보고 스스로 단서를 찾는 힘을 잘 보여 주었습니다. %s".formatted(
                    child,
                    m.videoSucceeded()
                            ? "이어진 영상편지에서도 목표 표정과 공감 표현을 끝까지 완성해 훌륭한 상호작용 동기를 보였습니다."
                            : "힌트를 들으며 끝까지 대화를 이어 간 태도가 매우 긍정적입니다.");
        } else {
            strength = "%s 아동은 낯설 수 있는 감정 문제 앞에서도 '잘 모르겠어' 또는 재선택으로 도움을 요청하며 끝까지 참여했습니다."
                    .formatted(child);
        }

        String receptive = buildReceptiveParagraph(child, m);
        String expressive = buildExpressiveParagraph(child, m, emotionKo);
        String clinical = buildCounselorImpression(m);
        String safety = buildSafetyParagraph(m);

        List<HomeMissionItem> missions = buildNonDuplicateMissions(req, m, emotionKo, targetSkill, ragDocs);

        EmotionType nextEmotion = nextEmotion(req, m);
        String nextSkill = req.childProfile().weakestTargetSkill() != null
                ? req.childProfile().weakestTargetSkill()
                : targetSkill;
        String levelGuidance = "현재 의사소통 수준 %d단계를 유지하되, %s"
                .formatted(req.childProfile().commLevel(),
                        m.avgDialogueLatencyMs() != null && m.avgDialogueLatencyMs() >= 6000
                                ? "선택 전 시각적 대기 시간(5~6초)을 충분히 보장하는 전략을 권장합니다."
                                : "일상 속 감정 이유 묻기 질문으로 자발적 문장 확장을 유도해 주세요.");
        String focus = m.dominantExpressionCue() != null
                ? "거울·역할놀이를 통한 비언어 표정 단서(%s)와 자발적 눈맞춤 유지 관찰이 필요합니다.".formatted(m.dominantExpressionCue().koreanHint())
                : "배운 감정 표현을 또래 및 가족과의 실제 놀이 상황에서 일반화하는지 확인해 주세요.";

        return new GrowthReportDetail(
                overview,
                strength,
                receptive,
                expressive,
                clinical,
                safety,
                missions,
                new NextSessionPlan(nextEmotion, nextSkill, levelGuidance, focus)
        );
    }

    private static String buildReceptiveParagraph(String child, ClinicalMetricsSummary m) {
        if (m.turnSummaries().isEmpty()) {
            return "%s 아동이 짧은 대화에 답한 기록이 없어 감정 읽기와 상황 이해는 평가하지 않았습니다.".formatted(child);
        }
        StringBuilder sb = new StringBuilder();
        sb.append("짧은 대화 1~3턴에서 1차 독립 정답률은 %.1f%%였으며, 오답 시도는 총 %d회, '잘 모르겠어' 선택은 %d회 관찰되었습니다. "
                .formatted(m.overallFirstTryAccuracy(), m.totalWrongCount(), m.totalUnknownCount()));
        for (TurnAnalysis t : m.turnSummaries()) {
            sb.append(t.turnNo()).append("턴은 ")
                    .append(promptLevelKorean(t.promptLevel())).append(" 수준으로 반응했습니다. ");
        }
        if (m.avgDialogueLatencyMs() != null) {
            sb.append("답을 고르기까지 평균 약 %.1f초가 걸렸습니다.".formatted(m.avgDialogueLatencyMs() / 1000.0));
        }
        return sb.toString().trim();
    }

    private static String buildExpressiveParagraph(String child, ClinicalMetricsSummary m, String emotionKo) {
        if (!m.videoLetterPerformed()) {
            return m.videoPromptLevel() == VideoPromptLevel.SKIPPED_QUIT
                    ? "%s 아동이 4턴 마무리에서 [종료]를 선택해 영상편지 표현 과제는 이번 회기에서 쉬어 갔습니다.".formatted(child)
                    : "영상편지 수행 이력이 기록되지 않아 비언어 표정 및 자발화 평가는 추후 회기에서 확인이 필요합니다.";
        }
        String eyeStr = m.avgEyeContactRatio() != null ? m.avgEyeContactRatio() + "%" : "미측정";
        String speechStr = m.actualSpeeches().isEmpty() ? "(발화 미기록)" : "\"" + String.join(" / ", m.actualSpeeches()) + "\"";
        StringBuilder sb = new StringBuilder();
        sb.append("영상편지(목표: %s)는 총 %d회 시도 중 %s 단계로 마쳤으며, 평균 눈맞춤 비율은 %s입니다. "
                .formatted(emotionKo, m.videoAttemptCount(), videoPromptKorean(m.videoPromptLevel()), eyeStr));
        sb.append("아동의 실제 발화는 %s로 확인되었습니다. ".formatted(speechStr));
        if (!m.confusedEmotions().isEmpty()) {
            sb.append("표정 혼동 경향(%s)이 관찰되었으며, ".formatted(ReportWords.toKorean(String.join(", ", m.confusedEmotions()))));
        }
        if (m.dominantExpressionCue() != null) {
            sb.append("보완이 필요한 얼굴 단서는 '%s'로 분석되었습니다. ".formatted(m.dominantExpressionCue().koreanHint()));
        }
        if (m.noFaceCount() > 0 || m.noResponseCount() > 0 || m.lowVolumeCount() > 0) {
            sb.append("특이 신호로 얼굴 미인식 %d회, 무응답 %d회, 작은 목소리 감지 %d회가 기록되었습니다."
                    .formatted(m.noFaceCount(), m.noResponseCount(), m.lowVolumeCount()));
        }
        return sb.toString().trim();
    }

    private static String buildCounselorImpression(ClinicalMetricsSummary m) {
        if (m.turnSummaries().isEmpty() && !m.videoLetterPerformed()) {
            return "이번 회기는 답변과 영상편지 기록이 없어 소견을 내지 않습니다. 다음 회기의 수행을 보고 평가해 주세요.";
        }
        String gapMsg = switch (m.receptiveExpressiveGap()) {
            case RECEPTIVE_HIGHER_THAN_EXPRESSIVE ->
                    "짧은 대화를 통한 수용적 상황·감정 이해는 양호하나, 카메라 앞에서 표정과 자발화를 동시에 통합 산출하는 표현 단계에서 상대적 부담이 나타납니다.";
            case EXPRESSIVE_HIGHER_THAN_RECEPTIVE ->
                    "초기 단서 해석에는 시각적·언어적 촉구가 일부 필요했으나, 영상편지 비언어·구어 표현 단계에서는 높은 몰입도와 자발성을 보였습니다.";
            case BALANCED_HIGH ->
                    "수용언어 이해와 비언어·구어 표현 영역이 모두 고르게 안정적인 수행을 보이고 있어, 실제 또래 상황에서의 일반화 연습으로 확장하기 좋은 단계입니다.";
            case BOTH_NEED_SUPPORT ->
                    "수용적 단서 해독과 표현적 산출 모두에서 단계적 촉구(언어 힌트 및 모델링)를 지속하며 성공 경험을 반복 축적할 필요가 있습니다.";
            case CHAT_ONLY_SESSION ->
                    "이번 회기는 짧은 대화(수용 중심)까지만 진행되어 표현 영역의 직접 관찰은 다음 회기의 [영상편지] 시도와 연계해 평가하는 것이 좋습니다.";
        };
        String trendMsg = m.eyeContactDeltaFromPrev() != null
                ? " 이전 회기 대비 평균 눈맞춤 비율 변화는 %+.1f%%p입니다.".formatted(m.eyeContactDeltaFromPrev())
                : "";
        return gapMsg + trendMsg;
    }

    private static String buildSafetyParagraph(ClinicalMetricsSummary m) {
        if (m.safetyAlertCount() == 0) {
            return "이번 회기의 짧은 대화 및 영상편지 발화에서 자해·폭력·심한 불안 등 안전 알림 대상 위험 발화는 감지되지 않았습니다.";
        }
        ConsolidatedAlert first = m.consolidatedAlerts().get(0);
        return "총 %d건의 주의가 필요한 발화(%s / %s)가 감지되어 AI 응답을 안정화 문구로 즉시 전환하고 보호자 알림을 생성했습니다. 보호자 및 담당 상담사는 아동의 최근 정서 상태와 발화 배경을 우선 확인해 주시기 바랍니다."
                .formatted(m.safetyAlertCount(), first.source().name(), first.category().name());
    }

    private static List<HomeMissionItem> buildNonDuplicateMissions(
            ReportGenerateRequest req,
            ClinicalMetricsSummary m,
            String emotionKo,
            String targetSkill,
            List<RagDocumentInput> ragDocs
    ) {
        String prevTitle = (req.previousBaseline() != null
                && req.previousBaseline().lastHomeMission() != null
                && !req.previousBaseline().lastHomeMission().isBlank())
                ? req.previousBaseline().lastHomeMission().trim()
                : (req.childProfile().lastHomeMission() != null && !req.childProfile().lastHomeMission().isBlank()
                        ? req.childProfile().lastHomeMission().trim()
                        : null);
        String baseTitle1 = m.dominantExpressionCue() != null
                ? "거울 보며 " + emotionKo + " 표정 3초 놀이"
                : emotionKo + " 마음 단어 카드 찾기 놀이";
        if (baseTitle1.equals(prevTitle)) {
            baseTitle1 = "역할놀이로 " + targetSkill + " 연습";
        }
        String cueGuide = m.dominantExpressionCue() != null
                ? m.dominantExpressionCue().koreanHint() + " 포인트에 맞춰 3초간 거울을 함께 보며 표정을 지어 봅니다."
                : "그림책이나 사진 속 인물의 표정을 짚어 보며 기분 이름을 함께 말해 봅니다.";
        String ragHint = !ragDocs.isEmpty() ? ragDocs.get(0).title() : targetSkill;

        HomeMissionItem m1 = new HomeMissionItem(
                baseTitle1,
                targetSkill,
                "손거울 또는 그림책 1권 준비 (" + ragHint + " 활동 연계)",
                "엄마랑 " + emotionKo + " 표정 한번 지어 볼까? 우와, 눈과 입이 참 잘 움직였네!",
                cueGuide + " 아이가 대답하기 전 최소 5초 이상 기다려 주세요.",
                10
        );
        HomeMissionItem m2 = new HomeMissionItem(
                "잠들기 전 오늘의 한마디 나누기",
                targetSkill,
                "취침 전 5분, 하루 중 기억남은 순간 1가지 떠올리기",
                "오늘 가장 기억에 남았던 기분은 어떤 색깔이었어? 엄마한테 들려줄래?",
                "아이가 단어로만 답해도 전체 문장으로 따뜻하게 되받아(확장 모델링) 주세요.",
                5
        );
        return List.of(m1, m2);
    }

    private static String resolveTargetSkill(ReportGenerateRequest req) {
        if (req.targetSkill() != null && !req.targetSkill().isBlank()) {
            return req.targetSkill().trim();
        }
        if (req.childProfile().weakestTargetSkill() != null && !req.childProfile().weakestTargetSkill().isBlank()) {
            return req.childProfile().weakestTargetSkill().trim();
        }
        return "감정 공감";
    }

    /** 이번 감정을 스스로 해내지 못했으면 같은 감정을 한 번 더, 해냈으면 약한 감정이나 다음 감정으로 간다. */
    static EmotionType nextEmotion(ReportGenerateRequest req, ClinicalMetricsSummary m) {
        boolean readFeeling = m.turnSummaries().stream()
                .anyMatch(t -> t.turnRole() == TurnRole.EMOTION && t.firstTryCorrect());
        boolean expressedAlone = m.videoSucceeded() && m.videoPromptLevel() != VideoPromptLevel.GUIDED_MODELING_3RD;
        if (req.targetEmotion() != null && !(readFeeling && expressedAlone)) {
            return req.targetEmotion();
        }
        EmotionType weakest = req.childProfile().resolveWeakestEmotion();
        return weakest != null ? weakest : nextRotationEmotion(req.targetEmotion());
    }

    /** 측정하지 않은 영역은 모델이 쓴 문장 대신 측정하지 않았다는 문장을 쓴다. */
    private static GrowthReportDetail withoutUnmeasuredClaims(GrowthReportDetail d, String child, ClinicalMetricsSummary m,
                                                             String emotionKo) {
        boolean noChat = m.turnSummaries().isEmpty();
        boolean noVideo = !m.videoLetterPerformed();
        if (!noChat && !noVideo) {
            return d;
        }
        return new GrowthReportDetail(
                d.sessionOverview(),
                d.parentStrengthSummary(),
                noChat ? buildReceptiveParagraph(child, m) : d.receptiveCognitiveAnalysis(),
                noVideo ? buildExpressiveParagraph(child, m, emotionKo) : d.expressiveNonverbalAnalysis(),
                d.counselorClinicalImpression(),
                d.safetyObservation(),
                d.homeMissions(),
                d.nextSessionPlan());
    }

    private static EmotionType nextRotationEmotion(EmotionType current) {
        EmotionType[] values = EmotionType.values();
        return values[(current.ordinal() + 1) % values.length];
    }

    private static SessionClinicalSnapshot buildClinicalSnapshot(
            ReportGenerateRequest req,
            ClinicalMetricsSummary m,
            List<ReportGenerateRequest.VideoLetterAttemptMetric> videoAttempts,
            String targetSkill
    ) {
        String placeName = req.placeCode() == PlaceCode.BAKERY ? "빵집" : "놀이터";
        String targetEmotion = req.targetEmotion() != null ? req.targetEmotion().name() : null;
        String closingChoice = req.closingChoice() != null ? req.closingChoice().name() : null;
        Double firstTryAccuracy = m.turnSummaries().isEmpty() ? null : m.overallFirstTryAccuracy();

        List<TurnSnapshot> turns = m.turnSummaries().stream()
                .map(t -> new TurnSnapshot(
                        t.turnNo(),
                        t.turnRole() != null ? t.turnRole().name() : "UNKNOWN",
                        t.firstTryCorrect(),
                        t.totalAttempts(),
                        promptCode(t.promptLevel()),
                        t.avgResponseLatencyMs(),
                        turnNote(t)
                ))
                .toList();

        List<AttemptSnapshot> attempts = videoAttempts.stream()
                .map(a -> new AttemptSnapshot(
                        a.attemptNo(),
                        a.isGuided(),
                        a.targetEmotion() != null ? a.targetEmotion().name() : null,
                        a.detectedEmotion() != null ? a.detectedEmotion().name() : null,
                        a.confidence(),
                        a.eyeContactRatio(),
                        a.speechWordCount(),
                        a.speechText(),
                        a.isSuccess(),
                        a.isBlocked(),
                        a.exceptionType() != null ? a.exceptionType().name() : null
                ))
                .toList();

        List<AlertSnapshot> alerts = m.consolidatedAlerts().stream()
                .map(a -> new AlertSnapshot(
                        a.source() != null ? a.source().name() : "UNKNOWN",
                        a.category() != null ? a.category().name() : "UNKNOWN",
                        a.detectedText()
                ))
                .toList();

        long independentCount = m.turnSummaries().stream().filter(TurnAnalysis::firstTryCorrect).count();
        int totalTurns = m.turnSummaries().size();
        String goalStatus;
        String goalDetail;
        boolean receptiveStrong = totalTurns > 0 && m.overallFirstTryAccuracy() >= 99.0;
        boolean receptivePartial = totalTurns > 0 && m.overallFirstTryAccuracy() >= 50.0;
        if (!m.videoLetterPerformed()) {
            if (receptiveStrong) {
                goalStatus = "달성";
                goalDetail = "수용 " + independentCount + "/" + totalTurns + " 독립 (대화 회기)";
            } else if (receptivePartial) {
                goalStatus = "부분 달성";
                goalDetail = "수용 " + independentCount + "/" + totalTurns + " 독립 (영상편지 미실시)";
            } else {
                goalStatus = "미달성";
                goalDetail = "수용 " + independentCount + "/" + totalTurns + " 독립, 추가 촉구 필요";
            }
        } else if (receptiveStrong && m.videoSucceeded()) {
            goalStatus = "달성";
            goalDetail = "수용 " + independentCount + "/" + totalTurns + " 독립, 표현 충족";
        } else if (receptivePartial || m.videoSucceeded()) {
            goalStatus = "부분 달성";
            goalDetail = "수용 " + independentCount + "/" + totalTurns + " 독립, 표현 "
                    + (m.videoSucceeded() ? "충족" : "추가 연습 필요");
        } else {
            goalStatus = "미달성";
            goalDetail = "수용 " + independentCount + "/" + totalTurns + " 독립, 표현 미충족";
        }

        List<String> functions = new ArrayList<>();
        if (m.turnSummaries().stream().anyMatch(t -> t.turnRole() == com.onestep.ai.common.model.TurnRole.EMOTION && t.firstTryCorrect())) {
            functions.add("감정 명명");
        }
        if (m.turnSummaries().stream().anyMatch(t -> t.turnRole() == com.onestep.ai.common.model.TurnRole.SITUATION && t.firstTryCorrect())) {
            functions.add("원인 추론");
        }
        if (m.videoSucceeded()) {
            functions.add(targetSkill + " 표현");
        } else if (m.turnSummaries().stream().anyMatch(t -> t.turnRole() == com.onestep.ai.common.model.TurnRole.REACTION)) {
            functions.add("화용 반응 선택");
        }

        return new SessionClinicalSnapshot(
                placeName,
                req.npcName(),
                targetEmotion,
                targetSkill,
                req.durationSeconds(),
                closingChoice,
                firstTryAccuracy,
                m.avgEyeContactRatio(),
                m.eyeContactDeltaFromPrev(),
                m.avgSpeechWordCount(),
                m.receptiveExpressiveGap().name(),
                goalStatus,
                goalDetail,
                List.copyOf(functions),
                m.confusedEmotions(),
                m.safetyAlertCount(),
                turns,
                attempts,
                alerts
        );
    }

    private static String promptCode(ClinicalMetricsSummary.PromptLevel level) {
        return switch (level) {
            case INDEPENDENT -> "I";
            case VERBAL_HINT -> "V";
            case VISUAL_HIGHLIGHT -> "Vis";
            case UNKNOWN_ASSISTED -> "V";
            case NOT_RECORDED -> "-";
        };
    }

    private static String turnNote(TurnAnalysis t) {
        return switch (t.promptLevel()) {
            case INDEPENDENT -> "단서 기반 독립 정반응";
            case VERBAL_HINT -> "언어적 힌트 제공 후 정반응";
            case VISUAL_HIGHLIGHT -> "시각적 강조 촉구 후 정반응";
            case UNKNOWN_ASSISTED -> "도움 요청('잘 모르겠어') 후 해결";
            case NOT_RECORDED -> "기록 없음";
        };
    }

    static String promptLevelKorean(ClinicalMetricsSummary.PromptLevel level) {
        return switch (level) {
            case INDEPENDENT -> "독립 수행(1차 정답)";
            case VERBAL_HINT -> "언어적 힌트 후 정답";
            case VISUAL_HIGHLIGHT -> "시각적 강조 촉구 후 정답";
            case UNKNOWN_ASSISTED -> "'잘 모르겠어' 도움 요청 후 해결";
            case NOT_RECORDED -> "미기록";
        };
    }

    static String videoPromptKorean(VideoPromptLevel level) {
        return switch (level) {
            case INDEPENDENT_1ST -> "1차 독립 성공";
            case VOICE_COACHED_2ND -> "음성 코칭 후 2차 자가 수정 성공";
            case GUIDED_MODELING_3RD -> "모범 답안 모델링 따라 하기 성공";
            case NOT_COMPLETED -> "추가 연습 필요";
            case SKIPPED_QUIT -> "대화 후 종료 선택";
        };
    }

    private static long elapsedMs(long startNanos) {
        return Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);
    }
}
