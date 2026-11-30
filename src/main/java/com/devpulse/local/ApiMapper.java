package com.devpulse.local;

import com.devpulse.domain.Activity;
import com.devpulse.scoring.RecommendationEngine.Recommendation;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class ApiMapper {
    private ApiMapper() {
    }

    public static List<Map<String, Object>> recommendations(List<Recommendation> recommendations) {
        return recommendations.stream().map(ApiMapper::recommendation).toList();
    }

    private static Map<String, Object> recommendation(Recommendation recommendation) {
        Activity activity = recommendation.activity();
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("id", activity.id());
        data.put("repository", activity.repository());
        data.put("title", activity.title());
        data.put("kind", activity.kind());
        data.put("createdAt", activity.createdAt().toString());
        data.put("failed", activity.failed());
        data.put("reviewRequested", activity.reviewRequested());
        data.put("critical", activity.critical());
        data.put("recentCommits", activity.recentCommits());
        data.put("url", activity.url());
        List<Map<String, Object>> factors = recommendation.factors().stream().map(factor -> {
            Map<String, Object> values = new LinkedHashMap<>();
            values.put("factor", factor.factor());
            values.put("points", factor.points());
            values.put("maximum", factor.maximum());
            values.put("reason", factor.reason());
            return values;
        }).toList();
        return Map.of("activity", data, "score", recommendation.score(), "priority", recommendation.priority(),
                "modelVersion", recommendation.modelVersion(), "factors", factors);
    }
}
