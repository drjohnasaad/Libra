// Ported from Asabunko by Stiven Gjekaj (https://github.com/Stiven-Gjekaj/Asabunko).
// Copyright (C) 2026 Stiven Gjekaj. Modifications for Libra copyright (C) 2026 John Saad.
// Licensed under the GNU General Public License, version 3 or later. See LICENSE and NOTICE.
// Libra 1.5: every network request of a plugin goes through PluginGuard (licensed sources only).

import Foundation

extension BinaryFloatingPoint where Self: LosslessStringConvertible {
    /// The number as text, with no fraction when it has none: "12" for 12.0 and "12.5" for 12.5.
    /// A source or a title can give a number that no Int can hold. Its text is then the text of the number itself.
    public var plainText: String { Int(exactly: self).map(String.init) ?? String(self) }
}
