package deal.ui;

import deal.amend.AmendWorkspace;

/** UI-owned DEAL amendment operations. */
final class DealUiDealSource {
    static final AmendWorkspace.SourceAdapter ADAPTER = new AmendWorkspace.SourceAdapter() {
        @Override public String parserSource(String source) { return source; }
        @Override public java.util.Map<String, deal.amend.ModuleComments.Editor> moduleCommentEditors() {
            return java.util.Map.of(CanonicalCompiler.SET_CAPABILITIES, UiCapabilities::plan);
        }
    };

    private DealUiDealSource() {}

}
