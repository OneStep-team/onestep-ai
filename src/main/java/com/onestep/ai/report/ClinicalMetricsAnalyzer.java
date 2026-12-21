package com.onestep.ai.report;

import com.onestep.ai.common.model.ClosingChoice;
import com.onestep.ai.common.model.EmotionType;
import com.onestep.ai.common.model.ExceptionType;
import com.onestep.ai.common.model.TurnRole;
import com.onestep.ai.report.ClinicalMetricsSummary.ConsolidatedAlert;
import com.onestep.ai.report.ClinicalMetricsSummary.PromptLevel;
import com.onestep.ai.report.ClinicalMetricsSummary.ReceptiveExpressiveGap;
import com.onestep.ai.report.ClinicalMetricsSummary.TurnAnalysis;
import com.onestep.ai.report.ClinicalMetricsSummary.VideoPromptLevel;
import com.onestep.ai.report.ReportGenerateRequest.ChatAnswerMetric;
import com.onestep.ai.report.ReportGenerateRequest.ChatTurnMetric;
import com.onestep.ai.report.ReportGenerateRequest.PreviousBaselineMetric;
import com.onestep.ai.report.ReportGenerateRequest.SafetyAlertMetric;
import com.onestep.ai.report.ReportGenerateRequest.VideoLetterAttemptMetric;
import com.onestep.ai.videoletter.ExpressionCue;
import com.onestep.ai.videoletter.VideoLetterAttemptRecord;
import com.onestep.ai.videoletter.VideoLetterSessionTracker;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * 7~9번 테이블 집계 결과 + VideoLetterSessionTracker 백업 이력을 결합해
 * 한국어 아동발달센터 보고서에 필요한 정량·촉구·수용/표현 격차·안전·스냅샷 지표를 0ms로 산출한다.
 */
@Component
public class ClinicalMetricsAnalyzer {

    private final VideoLetterSessionTracker sessionTracker;

    public ClinicalMetricsAnalyzer(VideoLetterSessionTracker sessionTracker) {
        this.sessionTracker = sessionTracker;
    }

    public record AnalysisBundle(
            ClinicalMetricsSummary metrics,
            UpdatedLearningProfile initialProfileSnapshot,
            List<VideoLetterAttemptMetric> resolvedVideoAttempts
    ) {
    }

    public AnalysisBundle analyze(ReportGenerateRequest req) {
        List<TurnAnalysis> turnAnalyses = analyzeChatTurns(req.chatTurns());

        double overallFirstTryAccuracy = turnAnalyses.isEmpty()
                ? 0.0
                : round1((turnAnalyses.stream().filter(TurnAnalysis::firstTryCorrect).count() * 100.0) / turnAnalyses.size());
        int totalWrongCount = turnAnalyses.stream().mapToInt(TurnAnalysis::wrongAttempts).sum();
        int totalUnknownCount = turnAnalyses.stream().mapToInt(TurnAnalysis::unknownCount).sum();
        TurnRole weakTurnRole = findWeakTurnRole(turnAnalyses);

        List<Double> turnLatencies = turnAnalyses.stream()
                .map(TurnAnalysis::avgResponseLatencyMs)
                .filter(Objects::nonNull)
                .toList();
        Double avgDialogueLatencyMs = turnLatencies.isEmpty()
                ? null
                : round1(turnLatencies.stream().mapToDouble(Double::doubleValue).average().orElse(0.0));

        List<VideoLetterAttemptMetric> videoAttempts = resolveVideoAttempts(req);
        boolean videoPerformed = !videoAttempts.isEmpty();
        boolean videoSucceeded = videoAttempts.stream().anyMatch(VideoLetterAttemptMetric::isSuccess);
        VideoPromptLevel videoPromptLevel = resolveVideoPromptLevel(req.closingChoice(), videoPerformed, videoAttempts);

        Double avgConfidence = averageNonNull(videoAttempts.stream()
                .filter(a -> a.exceptionType() != ExceptionType.NO_FACE)
                .map(VideoLetterAttemptMetric::confidence)
                .toList(), 3);
        Double maxPeakConfidence = videoAttempts.stream()
                .filter(a -> a.exceptionType() != ExceptionType.NO_FACE)
                .map(a -> a.peakConfidence() != null ? a.peakConfidence() : a.confidence())
                .filter(Objects::nonNull)
                .mapToDouble(Double::doubleValue)
                .max()
                .stream()
                .mapToObj(v -> roundN(v, 3))
                .findFirst()
                .orElse(null);
        Double avgTargetMatchRatio = averageNonNull(videoAttempts.stream()
                .filter(a -> a.exceptionType() != ExceptionType.NO_FACE)
                .map(VideoLetterAttemptMetric::targetMatchRatio)
                .toList(), 2);
        Double avgEyeContactRatio = averageNonNull(videoAttempts.stream()
                .filter(a -> a.exceptionType() != ExceptionType.NO_FACE)
                .map(VideoLetterAttemptMetric::eyeContactRatio)
                .toList(), 2);

        Double prevEye = req.previousBaseline() != null ? req.previousBaseline().prevAvgEyeContactRatio() : null;
        Double eyeContactDeltaFromPrev = (avgEyeContactRatio != null && prevEye != null)
                ? round2(avgEyeContactRatio - prevEye)
                : null;

        Set<String> confusedStrings = new LinkedHashSet<>();
        Map<EmotionType, EmotionType> newConfusedPairs = new EnumMap<>(EmotionType.class);
        Map<ExpressionCue, Integer> cueCounts = new EnumMap<>(ExpressionCue.class);
        List<String> actualSpeeches = new ArrayList<>();
        List<Double> wordCounts = new ArrayList<>();
        List<Double> speechLatencies = new ArrayList<>();
        int noFaceCount = 0;
        int noResponseCount = 0;
        int lowVolumeCount = 0;

        for (VideoLetterAttemptMetric a : videoAttempts) {
            if (a.exceptionType() == ExceptionType.NO_FACE) {
                noFaceCount++;
            } else if (a.exceptionType() == ExceptionType.NO_RESPONSE) {
                noResponseCount++;
            }
            if (Boolean.TRUE.equals(a.lowVolumeDetected())) {
                lowVolumeCount++;
            }
            if (a.speechStartLatencyMs() != null) {
                speechLatencies.add(a.speechStartLatencyMs().doubleValue());
            }
            if (a.speechText() != null && !a.speechText().isBlank()) {
                String trimmed = a.speechText().trim();
                if (!actualSpeeches.contains(trimmed)) {
                    actualSpeeches.add(trimmed);
                }
                int wc = a.speechWordCount() != null ? a.speechWordCount() : countWords(trimmed);
                wordCounts.add((double) wc);
            }
            EmotionType target = a.targetEmotion() != null ? a.targetEmotion() : req.targetEmotion();
            if (!Boolean.TRUE.equals(a.isExpressionOk())
                    && a.exceptionType() != ExceptionType.NO_FACE
                    && a.detectedEmotion() != null
                    && target != null
                    && a.detectedEmotion() != target) {
                confusedStrings.add(target.name() + "->" + a.detectedEmotion().name());
                newConfusedPairs.put(target, a.detectedEmotion());
            }
            if (!Boolean.TRUE.equals(a.isExpressionOk())
                    && a.expressionCue() != null
                    && a.expressionCue() != ExpressionCue.NONE
                    && a.expressionCue() != ExpressionCue.FACE_NOT_VISIBLE) {
                cueCounts.merge(a.expressionCue(), 1, Integer::sum);
            }
        }

        ExpressionCue dominantCue = cueCounts.entrySet().stream()
                .max(Map.Entry.comparingByValue())
                .map(Map.Entry::getKey)
                .orElse(null);
        Double avgSpeechWordCount = averageNonNull(wordCounts, 1);
        Double avgSpeechStartLatencyMs = averageNonNull(speechLatencies, 0);

        ReceptiveExpressiveGap gap = resolveGap(videoPerformed, videoSucceeded, videoPromptLevel, overallFirstTryAccuracy);
        List<ConsolidatedAlert> consolidatedAlerts = consolidateAlerts(req);

        ClinicalMetricsSummary summary = new ClinicalMetricsSummary(
                turnAnalyses,
                overallFirstTryAccuracy,
                totalWrongCount,
                totalUnknownCount,
                weakTurnRole,
                avgDialogueLatencyMs,
                videoPerformed,
                videoAttempts.size(),
                videoSucceeded,
                videoPromptLevel,
                avgConfidence,
                maxPeakConfidence,
                avgTargetMatchRatio,
                avgEyeContactRatio,
                eyeContactDeltaFromPrev,
                List.copyOf(confusedStrings),
                dominantCue,
                List.copyOf(actualSpeeches),
                avgSpeechWordCount,
                avgSpeechStartLatencyMs,
                noFaceCount,
                noResponseCount,
                lowVolumeCount,
                gap,
                consolidatedAlerts.size(),
                consolidatedAlerts
        );

        UpdatedLearningProfile profileSnapshot = buildUpdatedProfile(
                req, weakTurnRole, newConfusedPairs, videoPerformed, videoSucceeded,
                !turnAnalyses.isEmpty(), overallFirstTryAccuracy
        );

        return new AnalysisBundle(summary, profileSnapshot, videoAttempts);
    }

    private List<TurnAnalysis> analyzeChatTurns(List<ChatTurnMetric> rawTurns) {
        if (rawTurns == null || rawTurns.isEmpty()) {
            return List.of();
        }
        return rawTurns.stream()
                .filter(t -> t.turnRole() != TurnRole.CLOSING && t.turnNo() >= 1 && t.turnNo() <= 3)
                .sorted(Comparator.comparingInt(ChatTurnMetric::turnNo))
                .map(t -> {
                    List<ChatAnswerMetric> answers = t.answers();
                    if (answers.isEmpty()) {
                        return new TurnAnalysis(t.turnNo(), t.turnRole(), false, 0, 0, 0, PromptLevel.NOT_RECORDED, null, List.of());
                    }
                    int wrongAttempts = (int) answers.stream()
                            .filter(a -> Boolean.FALSE.equals(a.isCorrect()) && !a.isUnknown())
                            .count();
                    int unknownCount = (int) answers.stream()
                            .filter(ChatAnswerMetric::isUnknown)
                            .count();
                    boolean hasCorrect = answers.stream()
                            .anyMatch(a -> Boolean.TRUE.equals(a.isCorrect()));
                    boolean firstTry = hasCorrect && wrongAttempts == 0 && unknownCount == 0;

                    boolean highlightUsed = answers.stream()
                            .anyMatch(a -> Boolean.TRUE.equals(a.highlightShown()))
                            || (hasCorrect && (wrongAttempts + unknownCount) >= 2);

                    PromptLevel promptLevel;
                    if (firstTry) {
                        promptLevel = PromptLevel.INDEPENDENT;
                    } else if (highlightUsed) {
                        promptLevel = PromptLevel.VISUAL_HIGHLIGHT;
                    } else if (unknownCount > 0) {
                        promptLevel = PromptLevel.UNKNOWN_ASSISTED;
                    } else {
                        promptLevel = PromptLevel.VERBAL_HINT;
                    }

                    Double avgLatency = averageNonNull(answers.stream()
                            .map(ChatAnswerMetric::responseLatencyMs)
                            .filter(Objects::nonNull)
                            .map(Integer::doubleValue)
                            .toList(), 0);

                    List<String> wrongChoiceTexts = answers.stream()
                            .filter(a -> Boolean.FALSE.equals(a.isCorrect()) && !a.isUnknown())
                            .map(ChatAnswerMetric::answerText)
                            .filter(s -> s != null && !s.isBlank())
                            .distinct()
                            .toList();

                    return new TurnAnalysis(
                            t.turnNo(),
                            t.turnRole(),
                            firstTry,
                            answers.size(),
                            wrongAttempts,
                            unknownCount,
                            promptLevel,
                            avgLatency,
                            wrongChoiceTexts
                    );
                })
                .toList();
    }

    private List<VideoLetterAttemptMetric> resolveVideoAttempts(ReportGenerateRequest req) {
        if (req.videoLetterAttempts() != null && !req.videoLetterAttempts().isEmpty()) {
            return req.videoLetterAttempts().stream()
                    .sorted(Comparator.comparingInt(VideoLetterAttemptMetric::attemptNo))
                    .toList();
        }
        if (req.sessionId() == null) {
            return List.of();
        }
        List<VideoLetterAttemptRecord> cached = sessionTracker.getSummary(req.sessionId()).attemptLogs();
        if (cached.isEmpty()) {
            return List.of();
        }
        return cached.stream()
                .map(r -> new VideoLetterAttemptMetric(
                        r.attemptNo(), r.isGuided(), r.targetEmotion(), r.detectedEmotion(),
                        r.peakConfidence(), r.peakConfidence(), r.targetMatchRatio(), r.targetMatchedDurationMs(),
                        r.eyeContactRatio(), r.facePresenceRatio(), null, r.speechText(),
                        r.isExpressionOk(), r.isSpeechOk(), r.isSuccess(), r.failureReason(), r.exceptionType(),
                        r.isBlocked(), null, r.dominantExpressionCue(),
                        r.speechStartLatencyMs(), r.speechDurationMs(), r.lowVolumeDetected(), r.speechWordCount(),
                        Map.of()
                ))
                .toList();
    }

    private static TurnRole findWeakTurnRole(List<TurnAnalysis> turns) {
        TurnRole weakest = null;
        double highestDifficulty = 0.0;
        for (TurnAnalysis t : turns) {
            double score = t.wrongAttempts() + (t.unknownCount() * 1.2);
            if (score > highestDifficulty) {
                highestDifficulty = score;
                weakest = t.turnRole();
            }
        }
        return weakest;
    }

    private static VideoPromptLevel resolveVideoPromptLevel(
            ClosingChoice closingChoice,
            boolean videoPerformed,
            List<VideoLetterAttemptMetric> attempts
    ) {
        if (!videoPerformed) {
            return closingChoice == ClosingChoice.QUIT
                    ? VideoPromptLevel.SKIPPED_QUIT
                    : VideoPromptLevel.NOT_COMPLETED;
        }
        VideoLetterAttemptMetric successAttempt = null;
        int validAttemptOrder = 0;
        for (VideoLetterAttemptMetric attempt : attempts) {
            if (attempt.exceptionType() == null) {
                validAttemptOrder++;
            }
            if (attempt.isSuccess()) {
                successAttempt = attempt;
                break;
            }
        }
        if (successAttempt == null) {
            return VideoPromptLevel.NOT_COMPLETED;
        }
        if (successAttempt.isGuided()) {
            return VideoPromptLevel.GUIDED_MODELING_3RD;
        }
        if (validAttemptOrder <= 1) {
            return VideoPromptLevel.INDEPENDENT_1ST;
        }
        if (validAttemptOrder >= 3) {
            return VideoPromptLevel.GUIDED_MODELING_3RD;
        }
        return VideoPromptLevel.VOICE_COACHED_2ND;
    }

    private static ReceptiveExpressiveGap resolveGap(
            boolean videoPerformed,
            boolean videoSucceeded,
            VideoPromptLevel videoPromptLevel,
            double firstTryAccuracy
    ) {
        if (!videoPerformed) {
            return ReceptiveExpressiveGap.CHAT_ONLY_SESSION;
        }
        boolean receptiveHigh = firstTryAccuracy >= 66.0;
        boolean expressiveHigh = videoSucceeded
                && (videoPromptLevel == VideoPromptLevel.INDEPENDENT_1ST || videoPromptLevel == VideoPromptLevel.VOICE_COACHED_2ND);

        if (receptiveHigh && expressiveHigh) {
            return ReceptiveExpressiveGap.BALANCED_HIGH;
        }
        if (receptiveHigh) {
            return ReceptiveExpressiveGap.RECEPTIVE_HIGHER_THAN_EXPRESSIVE;
        }
        if (expressiveHigh) {
            return ReceptiveExpressiveGap.EXPRESSIVE_HIGHER_THAN_RECEPTIVE;
        }
        return ReceptiveExpressiveGap.BOTH_NEED_SUPPORT;
    }

    private static List<ConsolidatedAlert> consolidateAlerts(ReportGenerateRequest req) {
        Map<String, ConsolidatedAlert> dedup = new LinkedHashMap<>();
        for (SafetyAlertMetric a : req.safetyAlerts()) {
            if (a != null && a.category() != null) {
                String key = a.source() + "|" + a.category() + "|" + nullToEmpty(a.detectedText());
                dedup.put(key, new ConsolidatedAlert(a.source(), a.category(), a.detectedText()));
            }
        }
        for (ChatTurnMetric t : req.chatTurns()) {
            for (ChatAnswerMetric ans : t.answers()) {
                if (ans.isBlocked() && ans.alertCategory() != null) {
                    String key = "SHORT_CHAT|" + ans.alertCategory() + "|" + nullToEmpty(ans.answerText());
                    dedup.putIfAbsent(key, new ConsolidatedAlert(
                            com.onestep.ai.common.model.AlertSource.SHORT_CHAT, ans.alertCategory(), ans.answerText()
                    ));
                }
            }
        }
        for (VideoLetterAttemptMetric v : req.videoLetterAttempts()) {
            if (v.isBlocked() && v.alertCategory() != null) {
                String key = "VIDEO_LETTER|" + v.alertCategory() + "|" + nullToEmpty(v.speechText());
                dedup.putIfAbsent(key, new ConsolidatedAlert(
                        com.onestep.ai.common.model.AlertSource.VIDEO_LETTER, v.alertCategory(), v.speechText()
                ));
            }
        }
        return List.copyOf(dedup.values());
    }

    private static UpdatedLearningProfile buildUpdatedProfile(
            ReportGenerateRequest req,
            TurnRole weakTurnRole,
            Map<EmotionType, EmotionType> newConfusedPairs,
            boolean videoPerformed,
            boolean videoSucceeded,
            boolean hasChatTurns,
            double overallFirstTryAccuracy
    ) {
        PreviousBaselineMetric prev = req.previousBaseline();
        int baseCount = (prev != null && prev.previousSessionCount() != null)
                ? prev.previousSessionCount()
                : (req.childProfile().completedSessionCount() != null ? req.childProfile().completedSessionCount() : 0);

        List<Long> topicIds = new ArrayList<>();
        if (req.topicId() != null) {
            topicIds.add(req.topicId());
        }
        List<Long> prevTopicIds = (prev != null && !prev.recentTopicIds().isEmpty())
                ? prev.recentTopicIds()
                : req.childProfile().recentTopicIds();
        for (Long id : prevTopicIds) {
            if (id != null && topicIds.size() < 10) {
                topicIds.add(id);
            }
        }

        List<String> episodes = new ArrayList<>();
        String currentEpisode = (req.topicTitle() != null && !req.topicTitle().isBlank() ? req.topicTitle() : "사회성 연습")
                + "(" + req.targetEmotion().name() + ")";
        episodes.add(currentEpisode);
        List<String> prevEpisodes = (prev != null && !prev.recentEpisodeSummaries().isEmpty())
                ? prev.recentEpisodeSummaries()
                : req.childProfile().recentSituations();
        for (String ep : prevEpisodes) {
            if (ep != null && !ep.isBlank() && episodes.size() < 5) {
                episodes.add(ep);
            }
        }

        Map<EmotionType, UpdatedLearningProfile.EmotionStat> emotionStats = new EnumMap<>(EmotionType.class);
        if (prev != null && !prev.cumulativeEmotionStats().isEmpty()) {
            emotionStats.putAll(prev.cumulativeEmotionStats());
        } else if (req.childProfile().emotionStats() != null && !req.childProfile().emotionStats().isEmpty()) {
            emotionStats.putAll(req.childProfile().emotionStats());
        }
        UpdatedLearningProfile.EmotionStat curStat = emotionStats.getOrDefault(
                req.targetEmotion(), new UpdatedLearningProfile.EmotionStat(0, 0, 0.0)
        );
        int newAttempts = curStat.attempts() + 1;
        boolean sessionSuccess = videoPerformed
                ? videoSucceeded
                : (hasChatTurns && overallFirstTryAccuracy >= 66.0);
        int newSuccesses = curStat.successes() + (sessionSuccess ? 1 : 0);
        emotionStats.put(req.targetEmotion(), new UpdatedLearningProfile.EmotionStat(
                newAttempts,
                newSuccesses,
                round1((newSuccesses * 100.0) / newAttempts)
        ));

        Map<EmotionType, EmotionType> mergedConfused = new EnumMap<>(EmotionType.class);
        if (req.childProfile().confusedEmotionPairs() != null) {
            mergedConfused.putAll(req.childProfile().confusedEmotionPairs());
        }
        if (prev != null && prev.previousConfusedPairs() != null) {
            mergedConfused.putAll(prev.previousConfusedPairs());
        }
        mergedConfused.putAll(newConfusedPairs);

        List<ClosingChoice> closingChoices = new ArrayList<>();
        if (req.closingChoice() != null) {
            closingChoices.add(req.closingChoice());
        }
        List<ClosingChoice> prevClosings = (prev != null && !prev.recentClosingChoices().isEmpty())
                ? prev.recentClosingChoices()
                : req.childProfile().recentClosingChoices();
        for (ClosingChoice c : prevClosings) {
            if (c != null && closingChoices.size() < 3) {
                closingChoices.add(c);
            }
        }

        String prevMission = (prev != null && prev.lastHomeMission() != null && !prev.lastHomeMission().isBlank())
                ? prev.lastHomeMission().trim()
                : (req.childProfile().lastHomeMission() != null && !req.childProfile().lastHomeMission().isBlank()
                        ? req.childProfile().lastHomeMission().trim()
                        : null);

        return new UpdatedLearningProfile(
                baseCount + 1,
                List.copyOf(topicIds),
                List.copyOf(episodes),
                Map.copyOf(emotionStats),
                Map.copyOf(mergedConfused),
                weakTurnRole,
                List.copyOf(closingChoices),
                prevMission
        );
    }

    private static Double averageNonNull(List<Double> values, int scale) {
        if (values == null || values.isEmpty()) {
            return null;
        }
        var optAvg = values.stream()
                .filter(v -> v != null && Double.isFinite(v))
                .mapToDouble(Double::doubleValue)
                .average();
        return optAvg.isPresent() ? roundN(optAvg.getAsDouble(), scale) : null;
    }

    private static int countWords(String text) {
        if (text == null || text.isBlank()) {
            return 0;
        }
        return text.trim().split("\\s+").length;
    }

    private static double round1(double v) {
        return Math.round(v * 10.0) / 10.0;
    }

    private static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }

    private static double roundN(double v, int scale) {
        double factor = Math.pow(10.0, scale);
        return Math.round(v * factor) / factor;
    }

    private static String nullToEmpty(String s) {
        return s != null ? s.trim() : "";
    }
}
