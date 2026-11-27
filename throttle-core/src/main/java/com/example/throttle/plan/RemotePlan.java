package com.example.throttle.plan;

import java.util.List;
import java.util.Map;

/** Documento estável do {@link ResolvedPlan} trocado entre o admin e o engine. */
public record RemotePlan(String tenant, String plan, boolean suspended, Map<String, List<RemoteLimit>> policies) {
}
