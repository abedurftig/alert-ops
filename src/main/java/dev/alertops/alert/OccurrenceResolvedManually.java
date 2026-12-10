package dev.alertops.alert;

import java.time.Instant;
import java.util.Map;

/**
 * Published, synchronously and in the resolving transaction, when an operator resolved an
 * occurrence.
 */
public record OccurrenceResolvedManually(long occurrenceId, Map<String, String> labels, Instant resolvedAt) {

}
