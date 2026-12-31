// Ported from Asabunko by Stiven Gjekaj (https://github.com/Stiven-Gjekaj/Asabunko).
// Copyright (C) 2026 Stiven Gjekaj. Modifications for Libra copyright (C) 2026 John Saad.
// Licensed under the GNU General Public License, version 3 or later. See LICENSE and NOTICE.

import Foundation

/// How the pages of a comic go: left to right, right to left (manga), or one vertical column (webtoon).
public enum ReadingMode: String, Codable, Sendable, CaseIterable {
    case leftToRight, rightToLeft, vertical
}
