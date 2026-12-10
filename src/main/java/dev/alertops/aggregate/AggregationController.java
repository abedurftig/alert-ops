package dev.alertops.aggregate;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import dev.alertops.alert.AccessScope;
import dev.alertops.alert.AlertOccurrence;
import dev.alertops.alert.FilterOptions;
import dev.alertops.alert.LabelFilter;
import dev.alertops.alert.ManualResolveService;
import dev.alertops.config.AlertOpsProperties;
import dev.alertops.rule.HandlingRule;
import dev.alertops.rule.RuleMatch;
import dev.alertops.rule.RuleService;
import dev.alertops.silence.Silence;
import dev.alertops.silence.SilenceService;
import dev.alertops.support.Htmx;
import dev.alertops.support.Labels;
import jakarta.servlet.http.HttpServletRequest;

import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
class AggregationController {

	private static final String LABEL_PARAM_PREFIX = "l.";

	private final AggregationService aggregations;

	private final RuleService rules;

	private final ManualResolveService resolveService;

	private final FilterOptions filterOptions;

	private final SilenceService silences;

	/** Default grouping when looking at all alerts (configurable, see AlertOpsProperties.Aggregations). */
	private final List<String> allGroupBy;

	AggregationController(AggregationService aggregations, RuleService rules, ManualResolveService resolveService,
			FilterOptions filterOptions, SilenceService silences, AlertOpsProperties properties) {
		this.aggregations = aggregations;
		this.rules = rules;
		this.resolveService = resolveService;
		this.filterOptions = filterOptions;
		this.silences = silences;
		this.allGroupBy = properties.aggregations().allGroupBy();
	}

	@GetMapping("/aggregations")
	String aggregations(@RequestParam(required = false) String rule, @RequestParam(required = false) String window,
			@RequestParam(required = false) String groupBy, @RequestParam Map<String, String> params,
			AccessScope scope, HttpServletRequest request, Model model) {
		List<HandlingRule> allRules = this.rules.findAll();
		AggregationQuery query = query(rule, window, groupBy, params, allRules, scope);
		if (Htmx.isHtmx(request)) {
			model.addAttribute("filter", query.filter());
		}
		else {
			this.filterOptions.addTo(model, query.filter());
		}
		model.addAttribute("rules", allRules);
		model.addAttribute("windows", TimeWindow.values());
		model.addAttribute("query", query);
		model.addAttribute("result", this.aggregations.aggregate(query));
		model.addAttribute("htmx", Htmx.isHtmx(request));
		return Htmx.isHtmx(request) ? "aggregations :: results" : "aggregations";
	}

	@GetMapping("/aggregations/group")
	String group(@RequestParam(required = false) String rule, @RequestParam(required = false) String window,
			@RequestParam(required = false) String groupBy, @RequestParam Map<String, String> params,
			AccessScope scope, Model model) {
		List<HandlingRule> allRules = this.rules.findAll();
		AggregationQuery query = query(rule, window, groupBy, params, allRules, scope);
		Map<String, String> labelValues = labelValues(query, params);
		List<AlertOccurrence> occurrences = this.aggregations.occurrences(query, labelValues);
		model.addAttribute("query", query);
		model.addAttribute("filter", query.filter());
		model.addAttribute("scopeName", scopeName(query.scope(), allRules));
		model.addAttribute("labelValues", labelValues);
		model.addAttribute("occurrences", occurrences);
		model.addAttribute("resolvable", occurrences.stream().filter(AlertOccurrence::isManuallyResolvable).count());
		List<Silence.Compiled> active = this.silences.active();
		model.addAttribute("groupSilences", SilenceService.matchingGroup(active, labelValues));
		Set<Long> silencedIds = occurrences.stream()
			.filter(o -> o.state().isOpen() && !SilenceService.matchingAlert(active, o.labels()).isEmpty())
			.map(AlertOccurrence::id)
			.collect(Collectors.toSet());
		model.addAttribute("silencedIds", silencedIds);
		model.addAttribute("silenceUrl", formUrl("/silences/new", query, labelValues));
		model.addAttribute("notifyUrl", formUrl("/notifications/new", query, labelValues));
		return "aggregation-group";
	}

	@PostMapping("/aggregations/group/resolve")
	String resolveGroup(@RequestParam(required = false) String rule, @RequestParam(required = false) String window,
			@RequestParam(required = false) String groupBy, @RequestParam(required = false) String comment,
			@RequestParam Map<String, String> params, AccessScope scope, Authentication authentication,
			RedirectAttributes redirect) {
		AggregationQuery query = query(rule, window, groupBy, params, this.rules.findAll(), scope);
		Map<String, String> labelValues = labelValues(query, params);
		List<Long> ids = this.aggregations.occurrences(query, labelValues)
			.stream()
			.filter(AlertOccurrence::isManuallyResolvable)
			.map(AlertOccurrence::id)
			.toList();
		int resolved = this.resolveService.resolveAll(ids, authentication.getName(), comment);
		redirect.addFlashAttribute("flash", resolved + " alert(s) resolved.");
		List<String> key = query.groupBy().stream().map(l -> labelValues.getOrDefault(l, "")).toList();
		return "redirect:" + AggregationService.drillUrl(query, key);
	}

	/** A form (new silence or notification) pre-filled with the group's label values, returning to the group. */
	private static String formUrl(String path, AggregationQuery query, Map<String, String> labelValues) {
		StringBuilder url = new StringBuilder(path).append("?back=");
		List<String> key = query.groupBy().stream().map(l -> labelValues.getOrDefault(l, "")).toList();
		url.append(encode(AggregationService.drillUrl(query, key)));
		labelValues.forEach((label, value) -> url.append('&')
			.append(encode(LABEL_PARAM_PREFIX + label))
			.append('=')
			.append(encode(value)));
		return url.toString();
	}

	private static String encode(String value) {
		return URLEncoder.encode(value, StandardCharsets.UTF_8);
	}

	private AggregationQuery query(String rule, String window, String groupBy, Map<String, String> params,
			List<HandlingRule> allRules, AccessScope accessScope) {
		RuleScope scope = RuleScope.parse(rule);
		List<String> requested = Labels.parseList(groupBy);
		List<String> effective = requested.isEmpty() ? defaultGroupBy(scope, allRules) : requested;
		LabelFilter filter = LabelFilter.of(params.get("cluster"), params.get("namespace"), params.get("filter"))
			.within(accessScope);
		return new AggregationQuery(scope, TimeWindow.fromKey(window), effective, filter);
	}

	private List<String> defaultGroupBy(RuleScope scope, List<HandlingRule> allRules) {
		return switch (scope.kind()) {
			case ALL -> this.allGroupBy;
			case DEFAULT -> RuleMatch.DEFAULT.groupBy();
			case RULE -> allRules.stream()
				.filter(r -> r.id().equals(scope.ruleId()))
				.findFirst()
				.map(HandlingRule::groupBy)
				.orElse(RuleMatch.DEFAULT.groupBy());
		};
	}

	private static String scopeName(RuleScope scope, List<HandlingRule> allRules) {
		return switch (scope.kind()) {
			case ALL -> "All alerts";
			case DEFAULT -> "Alerts without a matching rule";
			case RULE -> allRules.stream()
				.filter(r -> r.id().equals(scope.ruleId()))
				.findFirst()
				.map(r -> "Rule: " + r.name())
				.orElse("Unknown rule");
		};
	}

	private static Map<String, String> labelValues(AggregationQuery query, Map<String, String> params) {
		Map<String, String> values = new LinkedHashMap<>();
		for (String label : query.groupBy()) {
			String value = params.get(LABEL_PARAM_PREFIX + label);
			if (value != null) {
				values.put(label, value);
			}
		}
		return values;
	}

}
