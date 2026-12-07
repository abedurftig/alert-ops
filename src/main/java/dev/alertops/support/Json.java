package dev.alertops.support;

import java.util.List;
import java.util.Map;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.stereotype.Component;

/**
 * Small helper around Jackson for (de)serializing jsonb columns.
 */
@Component
public class Json {

	private static final TypeReference<Map<String, String>> STRING_MAP = new TypeReference<>() {
	};

	private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() {
	};

	private final JsonMapper mapper;

	public Json(JsonMapper mapper) {
		this.mapper = mapper;
	}

	public JsonMapper mapper() {
		return this.mapper;
	}

	public String write(Object value) {
		return this.mapper.writeValueAsString(value);
	}

	public String pretty(String json) {
		if (json == null) {
			return "";
		}
		return this.mapper.writerWithDefaultPrettyPrinter().writeValueAsString(this.mapper.readTree(json));
	}

	public Map<String, String> readStringMap(String json) {
		return (json == null) ? Map.of() : this.mapper.readValue(json, STRING_MAP);
	}

	public List<String> readStringList(String json) {
		return (json == null) ? List.of() : this.mapper.readValue(json, STRING_LIST);
	}

	public <T> T read(String json, Class<T> type) {
		return this.mapper.readValue(json, type);
	}

	public <T> T read(String json, TypeReference<T> type) {
		return this.mapper.readValue(json, type);
	}

}
