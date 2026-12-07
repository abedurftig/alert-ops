package dev.alertops.alert;

import java.time.Clock;
import java.time.Instant;
import java.util.Collection;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Manual resolution of sticky alerts by an operator.
 */
@Service
public class ManualResolveService {

	private final AlertRepository repository;

	private final Clock clock;

	public ManualResolveService(AlertRepository repository, Clock clock) {
		this.repository = repository;
		this.clock = clock;
	}

	/**
	 * Resolves the occurrence if it is still open and resolvable.
	 * @return {@code true} if the occurrence was resolved by this call
	 */
	@Transactional
	public boolean resolve(long occurrenceId, String user, String comment) {
		Instant now = this.clock.instant();
		String normalized = (comment == null || comment.isBlank()) ? null : comment.trim();
		boolean resolved = this.repository.resolveManually(occurrenceId, user, normalized, now);
		if (resolved) {
			this.repository.insertEvent(occurrenceId, null, now, AlertEvent.Type.MANUAL_RESOLVE, user, normalized);
		}
		return resolved;
	}

	@Transactional
	public int resolveAll(Collection<Long> occurrenceIds, String user, String comment) {
		int count = 0;
		for (Long id : occurrenceIds) {
			if (resolve(id, user, comment)) {
				count++;
			}
		}
		return count;
	}

}
