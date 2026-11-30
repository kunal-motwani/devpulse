package com.devpulse.scoring;

import com.devpulse.domain.Activity;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;

public class RecommendationEngine {
    private final List<PriorityRule> rules = Rules.defaults();

    public Recommendation score(Activity activity) {
        return score(activity, Instant.now());
    }

    public Recommendation score(Activity activity, Instant now) {
        List<PriorityRule.Contribution> factors = rules.stream()
                .map(rule -> rule.evaluate(activity, now)).toList();
        int total = factors.stream().mapToInt(PriorityRule.Contribution::points).sum();
        String priority = total >= 60 ? "High" : total >= 30 ? "Medium" : "Low";
        return new Recommendation(activity, total, priority, "weighted-v1", factors);
    }

    public List<Recommendation> rank(List<Activity> activities) {
        return rank(activities, Instant.now());
    }

    public List<Recommendation> rank(List<Activity> activities, Instant now) {
        return activities.stream().map(activity -> score(activity, now))
                .sorted(Comparator.comparingInt(Recommendation::score).reversed()
                        .thenComparing(item -> item.activity().id())).toList();
    }

    public record Recommendation(Activity activity, int score, String priority,
                                 String modelVersion, List<PriorityRule.Contribution> factors) {
    }
}
