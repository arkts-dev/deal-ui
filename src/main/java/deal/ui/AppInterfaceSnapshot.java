package deal.ui;

import deal.amend.CompilerProtocol.SemanticId;
import java.util.List;

/** DEAL UI's application schema, independent of the core amendment protocol. */
public record AppInterfaceSnapshot(String version, String fingerprint, String rootState,
        List<TypeSnapshot> types, List<TypeSnapshot> actions, List<String> capabilities) {
    public AppInterfaceSnapshot {
        types = List.copyOf(types);
        actions = List.copyOf(actions);
        capabilities = List.copyOf(capabilities);
    }

    public record TypeSnapshot(SemanticId id, String name, List<FieldSnapshot> fields) {
        public TypeSnapshot { fields = List.copyOf(fields); }
    }

    public record FieldSnapshot(String name, String type, boolean optional, boolean array) {}
}
