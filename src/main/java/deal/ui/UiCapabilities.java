package deal.ui;

import deal.amend.ModuleComments;
import deal.diagnostics.DiagnosticFacts;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.regex.Pattern;

final class UiCapabilities {
    private static final String FIELD = "capabilities";
    private static final String PREFIX = "// generated-capability: ";
    private static final String IDENTIFIER = "[a-z][a-z0-9]*(?:\\.[a-z0-9]+)*";
    private static final Pattern DIRECTIVE = Pattern.compile("//[ \\t]*generated-capability:[ \\t]*(" + IDENTIFIER + ")[ \\t]*");

    private UiCapabilities() {}

    static Map<String, String> payload(List<String> capabilities) {
        return Map.of(FIELD, String.join("\n", capabilities.stream()
                // Embedded line breaks do not turn one submitted identifier into several identifiers.
                .map(value -> value.isBlank() ? " " : value.replace("\r", "\\r").replace("\n", "\\n")).toList()));
    }

    static List<String> read(String source, String path) {
        var result = new ArrayList<String>();
        for (var line : ModuleComments.lines(source, path)) {
            var matcher = DIRECTIVE.matcher(line.text());
            if (matcher.matches()) result.add(matcher.group(1));
        }
        return List.copyOf(result);
    }

    static ModuleComments.Result plan(List<ModuleComments.Line> lines, Map<String, String> payload) {
        String submitted = payload.get(FIELD);
        if (payload.size() != 1 || submitted == null) return invalid("Expected a capabilities payload", payload.toString());
        var canonical = new TreeSet<String>();
        if (!submitted.isEmpty()) for (String value : submitted.split("\\R", -1)) {
            if (!value.matches(IDENTIFIER)) return invalid("Invalid host capability identifier: " + value, submitted);
            canonical.add(value);
        }
        return new ModuleComments.Edit(lines.stream().filter(line -> DIRECTIVE.matcher(line.text()).matches()).toList(),
                canonical.stream().map(capability -> PREFIX + capability).toList());
    }

    private static ModuleComments.Refusal invalid(String message, String actual) {
        return new ModuleComments.Refusal("CP1030", message, new DiagnosticFacts("amend.capability-set", "amend.change",
                "unique lowercase dotted capability identifiers", actual, List.of(
                "Choose valid capability identifiers and recheck the transaction; no capability is inferred or granted by this diagnostic.")));
    }
}
