import SwiftUI
#if canImport(Translation)
import Translation
#endif

/// "Translate" in the selection menu and "Translate page": Apple's Translation popover (iOS 17.4+, on device; no cloud keys).
/// On older iOS the item is hidden and the system's own Look Up / Translate in the edit menu remain.
enum Translate {
    static var available: Bool {
        #if canImport(Translation)
        if #available(iOS 17.4, *) { return true }
        #endif
        return false
    }
}

struct TranslateModifier: ViewModifier {
    @Binding var text: String?
    func body(content: Content) -> some View {
        #if canImport(Translation)
        if #available(iOS 17.4, *) {
            content.translationPresentation(isPresented: Binding(get: { text != nil }, set: { if !$0 { text = nil } }), text: text ?? "")
        } else {
            content
        }
        #else
        content
        #endif
    }
}
