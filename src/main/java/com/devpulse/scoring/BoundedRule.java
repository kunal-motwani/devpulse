package com.devpulse.scoring;

import com.devpulse.domain.Activity;
import java.time.Instant;

public abstract class BoundedRule implements PriorityRule {
    private final String factor;
    private final int maximum;

    protected BoundedRule(String factor, int maximum) {
        this.factor = factor;
        this.maximum = maximum;
    }

    protected abstract int points(Activity activity, Instant now);

    protected abstract String reason(Activity activity);

    @Override
    public final Contribution evaluate(Activity activity, Instant now) {
        int bounded = Math.clamp(points(activity, now), 0, maximum);
        return new Contribution(factor, bounded, maximum, reason(activity));
    }
}
