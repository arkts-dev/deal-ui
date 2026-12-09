package deal.ui;

import deal.amend.RepairDiagnosticRegistry;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import static deal.ui.UiRepairDiagnostics.Category.*;

/** UI syntax, framework and cross-artifact diagnostic inventory owned by the UI frontend. */
public final class UiRepairDiagnostics {
    private UiRepairDiagnostics() {}
    enum Category { UI_SYNTAX, UI_CONTRACT, RUNTIME, PROTOCOL }
    private static final Map<String, Category> CODES = codes();
    private static final RepairDiagnosticRegistry REGISTRY = RepairDiagnosticRegistry.core().extend(CODES.keySet());

    public static RepairDiagnosticRegistry registry() { return REGISTRY; }

    static String responsibility(String code) {
        var category = CODES.get(code);
        if (category == null) return null;
        return switch (category) {
            case UI_SYNTAX, UI_CONTRACT -> "SOURCE_CONTRACT";
            case RUNTIME -> "RUNTIME_CONTRACT";
            case PROTOCOL -> code.equals("CP2999") ? "COMPILER_CONTRACT" : "PROTOCOL_CONTRACT";
        };
    }

    private static Map<String, Category> codes() {
        var codes = new LinkedHashMap<String, Category>();
        register(codes, RUNTIME, List.of("UI3001", "UI3002", "UI3004"));
        register(codes, UI_SYNTAX, List.of("UI1001", "UI1002", "UI1003", "UI1004", "UI1005", "UI1006", "UI1007",
                        "UI1008", "UI1009", "UI1010", "UI1011", "UI1012", "UI1013", "UI1014", "UI1015", "UI1016",
                        "UI1020", "UI1021", "UI1022", "UI1023", "UI1024", "UI1025", "UI1026", "UI1027", "UI1028", "UI1029", "UI1030", "UI1031"));
        register(codes, UI_CONTRACT, List.of("UI2001", "UI2002", "UI2003", "UI2004", "UI2005", "UI2006", "UI2007",
                        "UI2008", "UI2010", "UI2011", "UI2012", "UI2013", "UI2014", "UI2015", "UI2016", "UI2017",
                        "UI2018", "UI2019", "UI2020", "UI2021", "UI2022", "UI2023", "UI2024", "UI2025", "UI2026",
                        "UI2027", "UI2028", "UI2029", "UI2030", "UI2031", "UI2032", "UI2033", "UI2034", "UI2035",
                        "UI2036", "UI2037", "UI2038", "UI2039", "UI2040", "UI2041", "UI2042", "UI2043", "UI2044",
                        "UI2045", "UI2046", "UI2047", "UI2048", "UI2049", "UI2050", "UI2051", "UI2052", "UI2053", "UI2060", "UI2061", "UI2062"));
        register(codes, PROTOCOL, List.of("CP2001", "CP2002", "CP2003", "CP2004", "CP2020", "CP2021", "CP2022",
                        "CP2023", "CP2024", "CP2025", "CP2026", "CP2999"));
        return Map.copyOf(codes);
    }

    private static void register(Map<String, Category> codes, Category category, List<String> listed) {
        for (String code : listed) {
            if (codes.putIfAbsent(code, category) != null || RepairDiagnosticRegistry.core().contains(code))
                throw new IllegalArgumentException("Duplicate UI diagnostic registration: " + code);
        }
    }
}
