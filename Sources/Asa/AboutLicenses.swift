// Libra 1.4: the license, the credits and the source code offer (GPL-3.0). Copyright (C) 2026 John Saad.
// Licensed under the GNU General Public License, version 3 or later. See LICENSE and NOTICE.

import SwiftUI

struct AboutLicensesView: View {
    private static func resource(_ name: String, _ ext: String) -> String {
        guard let u = Bundle.main.url(forResource: name, withExtension: ext), let t = try? String(contentsOf: u, encoding: .utf8) else { return "" }
        return t
    }

    var body: some View {
        List {
            Section {
                Text("Libra is free software under the GNU General Public License, version 3 or (at your option) any later version. You may share and change it under the terms of that license. It comes with no warranty.")
                Link(destination: URL(string: "https://github.com/drjohnasaad/Libra")!) {
                    Label("Source code: github.com/drjohnasaad/Libra", systemImage: "chevron.left.forwardslash.chevron.right")
                }
                Link(destination: URL(string: "https://www.gnu.org/licenses/gpl-3.0.html")!) { Label("GNU GPL version 3", systemImage: "doc.plaintext") }
            } header: { Text("License") }
            Section {
                VStack(alignment: .leading, spacing: 6) {
                    Text("Includes code from Asabunko by Stiven Gjekaj, GPL-3.0.").font(Karla.font(16, .bold))
                    Text("The comic and manga reader (paged, right to left, webtoon), the archive import (CBZ, CBR, CB7, CBT) with ComicInfo.xml, the OPDS browser, the Suwayomi client, the warm dark and paper look, the Continue reading widget, and the LNReader, Aidoku and Paperback plugin loaders (1.5, licensed sources only) come from Asabunko.")
                        .font(Karla.font(14)).foregroundStyle(Palette.textSecondary)
                }
                Link(destination: URL(string: "https://github.com/Stiven-Gjekaj/Asabunko")!) { Label("Asabunko on GitHub", systemImage: "link") }
            } header: { Text("Credits") }
            Section {
                NavigationLink("Karla typeface (SIL Open Font License 1.1)") { LicenseText(title: "Karla", text: Self.resource("Karla-OFL", "txt")) }
                NavigationLink("libarchive (BSD license, part of iOS)") { LicenseText(title: "libarchive", text: Self.libarchive) }
                NavigationLink("Notice") { LicenseText(title: "Notice", text: Self.resource("NOTICE", "txt")) }
            } header: { Text("Third-party licenses") }
        }
        .asaForm()
        .navigationTitle("License and credits")
        .asaScreen()
    }

    static let libarchive = """
    libarchive is part of iOS. Libra uses the system copy.

    Copyright (c) 2003-2018 Tim Kientzle and other contributors. All rights reserved.

    Redistribution and use in source and binary forms, with or without modification, are permitted provided that the following conditions are met: 1. Redistributions of source code must retain the above copyright notice, this list of conditions and the following disclaimer in this position and unchanged. 2. Redistributions in binary form must reproduce the above copyright notice, this list of conditions and the following disclaimer in the documentation and/or other materials provided with the distribution.

    THIS SOFTWARE IS PROVIDED BY THE AUTHOR(S) "AS IS" AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE ARE DISCLAIMED. IN NO EVENT SHALL THE AUTHOR(S) BE LIABLE FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR CONSEQUENTIAL DAMAGES (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF SUBSTITUTE GOODS OR SERVICES; LOSS OF USE, DATA, OR PROFITS; OR BUSINESS INTERRUPTION) HOWEVER CAUSED AND ON ANY THEORY OF LIABILITY, WHETHER IN CONTRACT, STRICT LIABILITY, OR TORT (INCLUDING NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE OF THIS SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.
    """
}

private struct LicenseText: View {
    let title: String
    let text: String
    var body: some View {
        ScrollView {
            Text(text.isEmpty ? "See the licenses folder of the source code." : text)
                .font(.system(.footnote, design: .monospaced))
                .textSelection(.enabled)
                .padding(asaGutter)
                .frame(maxWidth: .infinity, alignment: .leading)
        }
        .asaScreen()
        .navigationTitle(title)
    }
}
