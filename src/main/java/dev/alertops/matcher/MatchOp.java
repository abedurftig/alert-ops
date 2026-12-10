package dev.alertops.matcher;

import java.util.Arrays;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * Alertmanager-style matcher operators.
 */
public enum MatchOp {

	EQUAL("="), NOT_EQUAL("!="), REGEX("=~"), NOT_REGEX("!~");

	private final String symbol;

	MatchOp(String symbol) {
		this.symbol = symbol;
	}

	@JsonValue
	public String symbol() {
		return this.symbol;
	}

	public boolean isRegex() {
		return this == REGEX || this == NOT_REGEX;
	}

	@JsonCreator
	public static MatchOp fromSymbol(String symbol) {
		return Arrays.stream(values())
			.filter(op -> op.symbol.equals(symbol) || op.name().equalsIgnoreCase(symbol))
			.findFirst()
			.orElseThrow(() -> new IllegalArgumentException("Unknown matcher operator: " + symbol));
	}

}
