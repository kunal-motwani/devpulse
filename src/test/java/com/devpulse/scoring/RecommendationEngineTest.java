package com.devpulse.scoring;

import com.devpulse.domain.Activity;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;

class RecommendationEngineTest {
    @Test
    void maximumScoreMatchesExplanation() {
        Activity activity = new Activity("1", "owner/repo", "Task", "Issue",
                Instant.parse("2020-01-01T00:00:00Z"), true, true, true, 1000, "");
        var recommendation = new RecommendationEngine().score(activity, Instant.parse("2026-01-01T00:00:00Z"));
        assertEquals(100, recommendation.score());
        assertEquals(recommendation.score(), recommendation.factors().stream()
                .mapToInt(PriorityRule.Contribution::points).sum());
    }

    @Test
    void futureActivityDoesNotReceiveNegativeAgePoints() {
        Activity activity = new Activity("1", "owner/repo", "Task", Instant.parse("2030-01-01T00:00:00Z"));
        assertEquals(0, new RecommendationEngine().score(activity, Instant.parse("2026-01-01T00:00:00Z")).score());
    }
}
