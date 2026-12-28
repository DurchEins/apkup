package com.apkup.data.izzy

import com.google.gson.annotations.SerializedName

data class IzzyIndexResponse(
    val repo: IzzyRepoInfo? = null,
    val requests: IzzyRequestsInfo? = null,
    val apps: List<IzzyAppInfo> = emptyList(),
    val packages: Map<String, List<IzzyPackageInfo>> = emptyMap()
)

data class IzzyRepoInfo(
    val timestamp: Long = 0L,
    val version: Int = 0,
    val name: String = "",
    val description: String = "",
    val icon: String = "",
    val address: String = ""
)

data class IzzyRequestsInfo(
    val install: List<String> = emptyList(),
    val uninstall: List<String> = emptyList()
)

data class IzzyAppInfo(
    val packageName: String = "",
    val name: String = "",
    val summary: String = "",
    val description: String = "",
    val icon: String = "",
    val authorName: String = "",
    val categories: List<String> = emptyList(),
    @SerializedName(value = "sourceCode", alternate = ["source"])
    val source: String? = null,
    val suggestedVersionCode: String? = null,
    val whatsNew: String? = null
)

data class IzzyPackageInfo(
    val versionName: String = "",
    val versionCode: Long = 0L,
    val size: Long = 0L,
    val apkName: String = "",
    val hash: String = "",
    val hashType: String = "",
    val signer: String = "",
    val minSdkVersion: Int = 0,
    val targetSdkVersion: Int = 0,
    val nativecode: List<String>? = null,
    val added: Long = 0L,
    val sig: String = "",
    val maxSdkVersion: Int = 0,
    val releaseChannels: List<String>? = null,
    val whatsNew: String? = null
)

/**
 * Normalizes Gson-populated DTO fields after deserialization so explicit JSON `null` values
 * injected via reflection never trigger [NullPointerException] in downstream Kotlin code.
 */
@Suppress("USELESS_CAST")
internal fun IzzyRepoInfo.sanitized(): IzzyRepoInfo = copy(
    name = (name as String?).orEmpty(),
    description = (description as String?).orEmpty(),
    icon = (icon as String?).orEmpty(),
    address = (address as String?).orEmpty()
)

@Suppress("USELESS_CAST")
internal fun IzzyRequestsInfo.sanitized(): IzzyRequestsInfo = copy(
    install = (install as List<String?>?).orEmpty().filterNotNull(),
    uninstall = (uninstall as List<String?>?).orEmpty().filterNotNull()
)

@Suppress("USELESS_CAST")
internal fun IzzyAppInfo.sanitized(): IzzyAppInfo = copy(
    packageName = (packageName as String?).orEmpty(),
    name = (name as String?).orEmpty(),
    summary = (summary as String?).orEmpty(),
    description = (description as String?).orEmpty(),
    icon = (icon as String?).orEmpty(),
    authorName = (authorName as String?).orEmpty(),
    categories = (categories as List<String?>?).orEmpty().filterNotNull(),
    source = (source as String?)?.trim()?.takeIf { it.isNotEmpty() },
    suggestedVersionCode = (suggestedVersionCode as String?)?.trim()?.takeIf { it.isNotEmpty() },
    whatsNew = (whatsNew as String?)?.trim()?.takeIf { it.isNotEmpty() }
)

@Suppress("USELESS_CAST")
internal fun IzzyPackageInfo.sanitized(): IzzyPackageInfo = copy(
    versionName = (versionName as String?).orEmpty(),
    apkName = (apkName as String?).orEmpty(),
    hash = (hash as String?).orEmpty(),
    hashType = (hashType as String?).orEmpty(),
    signer = (signer as String?).orEmpty(),
    nativecode = (nativecode as List<String?>?)?.filterNotNull(),
    sig = (sig as String?).orEmpty(),
    releaseChannels = (releaseChannels as List<String?>?)
        ?.mapNotNull { it?.trim()?.takeIf(String::isNotEmpty) }
        ?.takeIf { it.isNotEmpty() },
    whatsNew = (whatsNew as String?)?.trim()?.takeIf { it.isNotEmpty() }
)

@Suppress("USELESS_CAST")
internal fun IzzyIndexResponse.sanitized(): IzzyIndexResponse = copy(
    repo = repo?.sanitized(),
    requests = requests?.sanitized(),
    apps = (apps as List<IzzyAppInfo?>?).orEmpty()
        .mapNotNull { it?.sanitized()?.takeIf { app -> app.packageName.isNotBlank() } },
    packages = (packages as Map<String?, List<IzzyPackageInfo?>?>?).orEmpty()
        .entries
        .mapNotNull { (pkg, list) ->
            val safePkg = pkg?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val safeList = list.orEmpty().mapNotNull { it?.sanitized() }
            if (safeList.isEmpty()) null else safePkg to safeList
        }
        .toMap()
)
