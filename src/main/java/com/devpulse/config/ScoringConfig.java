package com.devpulse.config;

import com.devpulse.scoring.RecommendationEngine;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class ScoringConfig {
    @Bean
    RecommendationEngine recommendationEngine() {
        return new RecommendationEngine();
    }
}
