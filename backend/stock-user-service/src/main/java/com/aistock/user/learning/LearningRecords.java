package com.aistock.user.learning;

import java.time.Instant;
import java.util.List;

/** E 批接口记录：偏好、学习目录、风险自测与知识测验。 */
public final class LearningRecords {
    private LearningRecords(){}

    public record PreferenceView(String homeMode,String explanationStyle,String onboardingState,boolean customized,long revision){}
    public record PreferenceInput(String homeMode,String explanationStyle,long revision){}
    public record RevisionInput(long revision){}

    public record LearningSection(String heading,String text){}
    public record LearningCategory(String id,String label){}
    public record LearningArticle(String id,String category,String title,List<String> keywords,String summary,List<LearningSection> sections){}
    public record LearningView(String homeMode,String explanationStyle,String latestRiskLevel,String latestRiskLevelLabel,String recommendationBasis,
                               List<String> recommendedIds,List<String> favoriteIds,List<LearningCategory> categories,List<LearningArticle> articles){}
    public record FavoriteResult(String articleId,boolean favorite,List<String> favoriteIds){}

    public record RiskOption(String id,String text,int score){}
    public record RiskQuestion(String id,String text,List<RiskOption> options){}
    public record RiskBand(String level,String label,int minScore,int maxScore,String summary){}
    public record RiskAnswerInput(String questionId,String optionId){}
    public record RiskAnswerView(String questionId,String optionId,String optionText,int score){}
    public record RiskAttempt(String attemptId,String quizVersion,int score,String level,String levelLabel,List<RiskAnswerView> answers,Instant createdAt){}
    public record RiskQuizView(String version,String title,String disclaimer,int maxRawScore,List<RiskQuestion> questions,List<RiskBand> scoring,RiskAttempt latest,List<RiskAttempt> history){}

    public record QuizChoice(String id,String text){}
    public record KnowledgeQuestion(String id,String articleId,String stem,List<QuizChoice> options){}
    public record KnowledgeAnswerInput(String questionId,String optionId){}
    public record KnowledgeAttemptAnswer(String questionId,String articleId,String stem,String selectedOptionId,String selectedText,
                                         String correctOptionId,String correctText,boolean correct,String explanation){}
    public record KnowledgeAttempt(String attemptId,String quizVersion,int total,int correctCount,String scorePercent,boolean allCorrect,
                                   List<KnowledgeAttemptAnswer> answers,Instant createdAt){}
    public record KnowledgeQuizView(String version,String title,String notice,int total,List<KnowledgeQuestion> questions,List<KnowledgeAttempt> history){}
}
