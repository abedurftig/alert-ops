package dev.alertops.config;

import java.util.List;
import java.util.Map;

import dev.alertops.config.AlertOpsProperties.Aggregations;
import org.junit.jupiter.api.Test;

import org.springframework.boot.context.properties.bind.BindException;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

class AlertOpsPropertiesTest {

	@Test
	void allGroupByDefaultsToTheWorkloadLabels() {
		assertThat(bind(Map.of()).allGroupBy()).containsExactly("alertname", "cluster", "namespace", "container");
	}

	@Test
	void allGroupByIsReadFromACommaSeparatedValue() {
		assertThat(bind(Map.of("alertops.aggregations.all-group-by", "alertname, service ,env,service")).allGroupBy())
			.containsExactly("alertname", "service", "env");
	}

	@Test
	void allGroupByRejectsInvalidLabelNames() {
		assertThatExceptionOfType(BindException.class)
			.isThrownBy(() -> bind(Map.of("alertops.aggregations.all-group-by", "alertname,k8s-namespace")))
			.withStackTraceContaining("invalid label name 'k8s-namespace'");
	}

	@Test
	void allGroupByMustNotBeEmpty() {
		assertThatExceptionOfType(IllegalArgumentException.class).isThrownBy(() -> new Aggregations(List.of(" ")))
			.withMessageContaining("at least one label");
	}

	private static Aggregations bind(Map<String, String> properties) {
		return new Binder(new MapConfigurationPropertySource(properties)).bindOrCreate("alertops.aggregations",
				Aggregations.class);
	}

}
