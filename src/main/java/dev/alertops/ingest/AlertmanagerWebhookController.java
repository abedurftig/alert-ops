package dev.alertops.ingest;

import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import dev.alertops.ingest.IngestionService.IngestResult;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Receiver for Alertmanager's {@code webhook_config}. The raw body is kept verbatim for
 * the audit log, so it is parsed and validated here rather than by message converters.
 */
@RestController
@RequestMapping("/api/v1/alertmanager")
public class AlertmanagerWebhookController {

	private static final Logger log = LoggerFactory.getLogger(AlertmanagerWebhookController.class);

	private final IngestionService ingestionService;

	private final JsonMapper jsonMapper;

	private final Validator validator;

	public AlertmanagerWebhookController(IngestionService ingestionService, JsonMapper jsonMapper,
			Validator validator) {
		this.ingestionService = ingestionService;
		this.jsonMapper = jsonMapper;
		this.validator = validator;
	}

	@PostMapping(path = "/webhook", consumes = MediaType.APPLICATION_JSON_VALUE)
	public ResponseEntity<Map<String, Object>> receive(@RequestBody String body) {
		AlertmanagerPayload payload;
		try {
			payload = this.jsonMapper.readValue(body, AlertmanagerPayload.class);
		}
		catch (JacksonException ex) {
			log.warn("Rejected unparsable webhook payload: {}", ex.getOriginalMessage());
			return ResponseEntity.badRequest().body(Map.of("error", "Invalid JSON: " + ex.getOriginalMessage()));
		}
		Set<ConstraintViolation<AlertmanagerPayload>> violations = (payload != null) ? this.validator.validate(payload)
				: Set.of();
		if (payload == null || !violations.isEmpty()) {
			String message = violations.stream()
				.map(v -> v.getPropertyPath() + " " + v.getMessage())
				.sorted()
				.collect(Collectors.joining("; "));
			log.warn("Rejected invalid webhook payload: {}", message);
			return ResponseEntity.badRequest().body(Map.of("error", "Invalid payload: " + message));
		}
		IngestResult result = this.ingestionService.ingest(payload, body);
		log.debug("Ingested notification {} ({} firing, {} resolved)", result.notificationId(), result.firing(),
				result.resolved());
		return ResponseEntity.ok(Map.of("notificationId", result.notificationId(), "firing", result.firing(),
				"resolved", result.resolved()));
	}

}
