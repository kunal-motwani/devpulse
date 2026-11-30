package com.devpulse.scoring;

import com.devpulse.domain.Activity;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

public final class Rules {
    private Rules() {
    }

    public static List<PriorityRule> defaults() {
        return List.of(new FailureRule(), new AgeRule(), new ReviewRule(), new ActivityRule(), new SeverityRule());
    }

    public static final class FailureRule extends BoundedRule {
        public FailureRule() {
            super("CI failure", 30);
        }
        protected int points(Activity activity, Instant now) {
            return activity.failed() ? 30 : 0;
        }
        protected String reason(Activity activity) {
            return activity.failed() ? "This workflow run failed." : "No failed run attached to this task.";
        }
    }

    public static final class AgeRule extends BoundedRule {
        public AgeRule() {
            super("Task age", 25);
        }
        protected int points(Activity activity, Instant now) {
            long days = Math.max(0, Duration.between(activity.createdAt(), now).toDays());
            return (int) Math.min(25, days * 5);
        }
        protected String reason(Activity activity) {
            return "Five points per complete day, capped at 25.";
        }
    }

    public static final class ReviewRule extends BoundedRule {
        public ReviewRule() {
            super("Review requested", 15);
        }
        protected int points(Activity activity, Instant now) {
            return activity.reviewRequested() ? 15 : 0;
        }
        protected String reason(Activity activity) {
            return "An outstanding review request contributes 15 points.";
        }
    }

    public static final class ActivityRule extends BoundedRule {
        public ActivityRule() {
            super("Repository activity", 20);
        }
        protected int points(Activity activity, Instant now) {
            return Math.min(20, activity.recentCommits());
        }
        protected String reason(Activity activity) {
            return "One point per recent commit, capped at 20.";
        }
    }

    public static final class SeverityRule extends BoundedRule {
        public SeverityRule() {
            super("Critical severity", 10);
        }
        protected int points(Activity activity, Instant now) {
            return activity.critical() ? 10 : 0;
        }
        protected String reason(Activity activity) {
            return "A critical or priority:critical label contributes 10 points.";
        }
    }
}
