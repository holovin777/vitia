package com.holovin.vitia.api;

import java.util.List;
import java.util.Map;

/** Data returned by a trusted module for one context, validated by the core. */
public record BrainPlan(Map<String, Double> goalOffsets,
                        Map<String, Integer> operationalParameters,
                        List<String> projectOrder) {}
