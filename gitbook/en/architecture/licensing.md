---
description: Project GPL-3.0-or-later license, APKUpdater attribution, weak copyleft rules (LGPL, MPL, EPL, CDDL, EUPL), and APK notice obligations.
icon: scale-balanced
---

# Licensing & Third-Party Notices

This page explains the project license and the usual license duties for software libraries in plain language. It is a guide, not legal advice. The exact license file and notices for each component always control.

## ApkUp's project license

ApkUp is based on [APKUpdater by rumboalla](https://github.com/rumboalla/apkupdater), which is licensed under the GNU General Public License (GPL). ApkUp has changed substantially, but the amount of new code does not erase the copyright or license conditions for code carried over from the original project.

The project notice in the [README](https://github.com/DurchEins/apkup/blob/main/README.md#-license--credits) says that recipients may use GPL version 3 **or any later version**. The precise SPDX identifier for that choice is [`GPL-3.0-or-later`](https://spdx.org/licenses/GPL-3.0-or-later.html).

- **`GPL-3.0-only`:** GPL version 3 is the only GPL version offered for that code.
- **`GPL-3.0-or-later`:** Recipients can choose GPL version 3 or a later version published by the Free Software Foundation.

“Or later” does not mean “any license.” It does not let someone change GPL code to MIT. If you share a program based on GPL code, you can charge money, but you must follow the GPL conditions. These normally include keeping copyright and license notices, providing the corresponding source code, and licensing the covered program under the GPL. Details depend on what code is combined and how it is shared.

Because ApkUp carries code from APKUpdater, changing the whole project to MIT or another incompatible license would normally require permission from every relevant copyright holder, or removing and independently rewriting all code that cannot be relicensed. New code that is truly separate may be licensed differently, but that does not change the license of the combined ApkUp program. Contributions from other people also need to be considered before changing the project's license.

## What “weak copyleft” means

“Weak copyleft” is a helpful nickname, not a promise that there are no duties. These licenses generally keep a defined part of a program under its original license, while allowing more freedom for separate parts. The boundary differs by license, so the examples below are simplified.

<details>
<summary>LGPL: the library has to stay replaceable</summary>

Imagine a closed-source photo app that uses an LGPL image library. The app may often keep its own license, but people who receive it must still be able to replace or modify the LGPL library and use it with the app. The distributor must provide the library's license and source as required. If the distributor changes the library itself, those library changes must follow the LGPL. Static linking can require additional object files or relinking information; the exact rules depend on the LGPL version and how the app is built. See the [GNU LGPL FAQ](https://www.gnu.org/licenses/gpl-faq.html#LGPLStaticVsDynamic).

**In short:** The library remains open to changes. The whole app does not automatically have to use the LGPL.
</details>

<details>
<summary>MPL 2.0: changed MPL files stay open</summary>

Imagine a program that includes an MPL-licensed `Parser.kt` file and separately written `Main.kt` and `Settings.kt` files. If the distributor changes `Parser.kt` and shares the program, the MPL-covered source and changes must be made available under the MPL and recipients must be told where to get them. Files that contain no MPL code can generally use another license. A single file that mixes MPL code into it can fall inside the MPL boundary. See Mozilla's [MPL 2.0 FAQ](https://www.mozilla.org/en-US/MPL/2.0/FAQ/).

**In short:** Follow the code file. Keep the changed MPL-covered files available under the MPL; separate files can have other terms.
</details>

<details>
<summary>EPL 2.0: changes to the covered program have conditions</summary>

Imagine a company changing an EPL-licensed Java tool and distributing the changed tool. The EPL sets conditions for distributing the covered program and its modified works, including making source available under the EPL and preserving notices. Separate modules may be licensed differently in some cases, but the line depends on what the EPL calls the covered “Program” and how the pieces fit together. Do not assume every library that is called from a separate module is automatically part of that program. Read [EPL 2.0, especially sections 3 and 4](https://www.eclipse.org/org/documents/epl-2.0/EPL-2.0.html).

**In short:** The changed EPL program stays available with its source and notices; separate parts may have different terms.
</details>

<details>
<summary>CDDL: covered source files and changes have to be supplied</summary>

Imagine a developer modifying a source file from a CDDL project and shipping a compiled product containing it. The CDDL requires covered software in executable form to also be available in source form, with the CDDL and required notices. Its definition of “Modifications” covers changed files and certain new files containing covered code. A larger product can include separate code under other terms, but the source boundary must be checked carefully. CDDL and GPL compatibility can be difficult; for example, the [GNU license list](https://www.gnu.org/licenses/license-list.html#CDDL) identifies CDDL's per-file copyleft as incompatible with the GNU GPL. Check the exact CDDL version and combination before distributing.

**In short:** Keep the covered CDDL files and changes available under CDDL. Do not assume they can be merged into GPL code without a compatibility review.
</details>

<details>
<summary>EUPL 1.2: reciprocal, with a compatibility list</summary>

Imagine a public-service team modifying an EUPL program and distributing the result. EUPL normally requires the original or derivative work to remain under EUPL (or a later EUPL version), with notices and source. EUPL 1.2 also lists certain compatible licenses, including GPLv3, for distributing a combined derivative in the cases described by its compatibility clause. This is a specific permission for compatible combinations; it does not simply erase the EUPL from the original component. See the [official EUPL text and compatibility information](https://interoperable-europe.ec.europa.eu/licence/european-union-public-licence-version-12-eupl).

**In short:** Keep EUPL code open, and use its compatibility list only for combinations that meet its conditions.
</details>

## Why library licenses matter for an APK

ApkUp's GPL license does not replace the licenses of third-party libraries included in the APK. A library may have its own copyright notice, license, and sometimes a `NOTICE` file. For example, Apache-2.0 generally permits use in many kinds of projects, but section 4 requires a copy of the Apache license and preservation of applicable notices. Read the [Apache License 2.0](https://www.apache.org/licenses/LICENSE-2.0).

A useful third-party notice list should be based on the exact release build and include:

1. Every library packaged into the release, including **transitive** libraries brought in by other libraries.
2. The library name, exact version, license identifier, copyright notice, and upstream project link.
3. Any required `NOTICE` text and a copy of each license text that must accompany distribution.
4. A compatibility check for combining each library with ApkUp's GPL-covered code.

The project README and website can point to those details, but an online link alone does not put required license copies inside or alongside an APK distributed to users. The release artifact also needs the required license and notice material in a usable form. An in-app “Open-source licenses” screen is one possible way to help users find those texts; the corresponding files still need to be included with the distribution.

The current Gradle declarations include AndroidX and OkHttp. Their projects publish Apache-2.0 licensing information ([AndroidX license](https://github.com/androidx/androidx/blob/androidx-main/LICENSE.txt), [OkHttp project](https://github.com/square/okhttp)). These are examples only: a complete release inventory must still check the exact versions, all transitive dependencies, and any component-specific `NOTICE` files.

{% hint style="warning" %}
The documentation in this repository is **not yet a complete, version-by-version inventory of all direct and transitive libraries packaged in the APK**. A complete inventory must be generated from the release dependency set and checked against the license and notice files supplied by each library. Until that is done, this page is an explanation, not the third-party notice bundle for an APK.
{% endhint %}

## Practical release checklist

- Generate the full resolved dependency list for the exact release variant, not only the libraries listed directly in Gradle.
- For each packaged component, check its published license, copyright notices, and any `NOTICE` file.
- Confirm the combination is compatible with the GPL terms that apply to ApkUp.
- Add a reviewed `THIRD_PARTY_NOTICES.md` and the required full license/notice texts to the repository.
- Include the required materials with each distributed APK and make them easy to find in the app. A website link is useful, but does not replace this step.
- Recheck the list whenever dependencies or the release packaging change.

Historical release tags can have different license files from the current branch. Check the exact source tag and APK for any release you redistribute; do not assume that a current license file silently changes the terms of an older release.
