package deal.ui;

import deal.amend.AmendWorkspace;

/** Length-preserving DEAL parser projection for Deal UI framework directives. */
final class DealUiDealSource {
    static final AmendWorkspace.SourceAdapter ADAPTER = new AmendWorkspace.SourceAdapter() {
        @Override public String parserSource(String source) { return DealUiDealSource.parserSource(source); }

        @Override public java.util.Map<String, deal.amend.ModuleComments.Editor> moduleCommentEditors() {
            return java.util.Map.of(CanonicalCompiler.SET_CAPABILITIES, UiCapabilities::plan);
        }
    };

    private DealUiDealSource() {}

    static String parserSource(String source) {
        return source.replaceAll(
                "(?m)^(\\s*)// @(ui-(?:update|effect|effect-policy|effect-failure))(\\s*)$",
                "$1//  $2$3");
    }
}
