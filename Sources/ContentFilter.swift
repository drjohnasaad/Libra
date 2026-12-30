import Foundation

/// "Show Islamic content" (Settings, off by default): when off, Islamic books are left out of shelves and search.
enum ContentFilter {
    static var showIslamic: Bool {
        get { UserDefaults.standard.bool(forKey: "showIslamicContent") }
        set { UserDefaults.standard.set(newValue, forKey: "showIslamicContent") }
    }
    static let words = ["quran", "qur'an", "qur’an", "koran", "islam", "muslim", "hadith", "sharia", "sufi", "prophet muhammad", "mohammedan",
                        "قرآن", "القرآن", "قران", "إسلام", "اسلام", "الإسلام", "الاسلام", "إسلامي", "اسلامي", "حديث شريف", "الحديث النبوي",
                        "صحيح البخاري", "صحيح مسلم", "فقه", "تفسير", "سنن", "السيرة النبوية", "صلى الله عليه وسلم", "رضي الله عنه",
                        "مسند", "الشافعي", "ابن تيمية", "البداية والنهاية", "مصنف", "شرح النووي", "رياض الصالحين"]
    static func isIslamic(_ text: String) -> Bool {
        let t = text.lowercased()
        return words.contains { t.contains($0) }
    }
    static func hides(_ b: CatalogBook) -> Bool {
        guard !showIslamic else { return false }
        return isIslamic(([b.title, b.author, b.summary] + b.subjects).joined(separator: " "))
    }
}
