package com.devpulse.scoring;

import com.devpulse.domain.Activity;
import java.time.Instant;

public interface PriorityRule {
    Contribution evaluate(Activity activity, Instant now);

    record Contribution(String factor, int points, int maximum, String reason) {
    }
}
