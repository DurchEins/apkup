package com.apkup.util.play

import java.util.Locale

/**
 * Privacy-preserving, static country-level Play Store region profile.
 *
 * Supplies generic, non-fingerprinting ITU E.212 MCC/MNC and representative IANA timezone values
 * keyed strictly by ISO 3166-1 alpha-2 country code. Never queries `TelephonyManager`, SIM state,
 * carrier metadata, or device-specific timezone settings.
 */
data class PlayStoreRegionProfile(
    val countryCode: String,
    val cellOperator: String,
    val simOperator: String,
    val timeZone: String
)

object PlayStoreRegion {
    const val AUTO_REGION_CODE = ""

    private val FALLBACK_PROFILE = PlayStoreRegionProfile(
        countryCode = "US",
        cellOperator = "310",
        simOperator = "38",
        timeZone = "UTC"
    )

    val SUPPORTED_REGIONS: List<PlayStoreRegionProfile> = listOf(
        PlayStoreRegionProfile("AR", "722", "310", "America/Argentina/Buenos_Aires"),
        PlayStoreRegionProfile("AT", "232", "01", "Europe/Vienna"),
        PlayStoreRegionProfile("AU", "505", "01", "Australia/Sydney"),
        PlayStoreRegionProfile("BD", "470", "01", "Asia/Dhaka"),
        PlayStoreRegionProfile("BE", "206", "01", "Europe/Brussels"),
        PlayStoreRegionProfile("BR", "724", "05", "America/Sao_Paulo"),
        PlayStoreRegionProfile("CA", "302", "720", "America/Toronto"),
        PlayStoreRegionProfile("CH", "228", "01", "Europe/Zurich"),
        PlayStoreRegionProfile("CL", "730", "01", "America/Santiago"),
        PlayStoreRegionProfile("CN", "460", "00", "Asia/Shanghai"),
        PlayStoreRegionProfile("CO", "732", "101", "America/Bogota"),
        PlayStoreRegionProfile("CZ", "230", "01", "Europe/Prague"),
        PlayStoreRegionProfile("DE", "262", "01", "Europe/Berlin"),
        PlayStoreRegionProfile("DK", "238", "01", "Europe/Copenhagen"),
        PlayStoreRegionProfile("EG", "602", "01", "Africa/Cairo"),
        PlayStoreRegionProfile("ES", "214", "01", "Europe/Madrid"),
        PlayStoreRegionProfile("FI", "244", "05", "Europe/Helsinki"),
        PlayStoreRegionProfile("FR", "208", "01", "Europe/Paris"),
        PlayStoreRegionProfile("GB", "234", "15", "Europe/London"),
        PlayStoreRegionProfile("GR", "202", "01", "Europe/Athens"),
        PlayStoreRegionProfile("HK", "454", "00", "Asia/Hong_Kong"),
        PlayStoreRegionProfile("HU", "216", "30", "Europe/Budapest"),
        PlayStoreRegionProfile("ID", "510", "10", "Asia/Jakarta"),
        PlayStoreRegionProfile("IE", "272", "01", "Europe/Dublin"),
        PlayStoreRegionProfile("IL", "425", "01", "Asia/Jerusalem"),
        PlayStoreRegionProfile("IN", "404", "45", "Asia/Kolkata"),
        PlayStoreRegionProfile("IT", "222", "01", "Europe/Rome"),
        PlayStoreRegionProfile("JP", "440", "10", "Asia/Tokyo"),
        PlayStoreRegionProfile("KE", "639", "02", "Africa/Nairobi"),
        PlayStoreRegionProfile("KR", "450", "05", "Asia/Seoul"),
        PlayStoreRegionProfile("MX", "334", "020", "America/Mexico_City"),
        PlayStoreRegionProfile("MY", "502", "12", "Asia/Kuala_Lumpur"),
        PlayStoreRegionProfile("NG", "621", "20", "Africa/Lagos"),
        PlayStoreRegionProfile("NL", "204", "08", "Europe/Amsterdam"),
        PlayStoreRegionProfile("NO", "242", "01", "Europe/Oslo"),
        PlayStoreRegionProfile("NZ", "530", "01", "Pacific/Auckland"),
        PlayStoreRegionProfile("PE", "716", "06", "America/Lima"),
        PlayStoreRegionProfile("PH", "515", "02", "Asia/Manila"),
        PlayStoreRegionProfile("PK", "410", "01", "Asia/Karachi"),
        PlayStoreRegionProfile("PL", "260", "01", "Europe/Warsaw"),
        PlayStoreRegionProfile("PT", "268", "01", "Europe/Lisbon"),
        PlayStoreRegionProfile("RO", "226", "01", "Europe/Bucharest"),
        PlayStoreRegionProfile("RU", "250", "01", "Europe/Moscow"),
        PlayStoreRegionProfile("SA", "420", "01", "Asia/Riyadh"),
        PlayStoreRegionProfile("SE", "240", "01", "Europe/Stockholm"),
        PlayStoreRegionProfile("SG", "525", "01", "Asia/Singapore"),
        PlayStoreRegionProfile("TH", "520", "01", "Asia/Bangkok"),
        PlayStoreRegionProfile("TR", "286", "01", "Europe/Istanbul"),
        PlayStoreRegionProfile("TW", "466", "92", "Asia/Taipei"),
        PlayStoreRegionProfile("UA", "255", "01", "Europe/Kyiv"),
        PlayStoreRegionProfile("AE", "424", "02", "Asia/Dubai"),
        PlayStoreRegionProfile("US", "310", "38", "America/New_York"),
        PlayStoreRegionProfile("VN", "452", "01", "Asia/Ho_Chi_Minh"),
        PlayStoreRegionProfile("ZA", "655", "01", "Africa/Johannesburg")
    )

    private val PROFILES_BY_COUNTRY: Map<String, PlayStoreRegionProfile> =
        SUPPORTED_REGIONS.associateBy { it.countryCode }

    private val VALID_ISO_COUNTRIES: Set<String> =
        Locale.getISOCountries().mapTo(HashSet()) { it.uppercase(Locale.ROOT) }

    fun normalizeRegionCode(raw: String?): String {
        val cleaned = raw?.trim()?.uppercase(Locale.ROOT).orEmpty()
        if (cleaned.isEmpty() || cleaned == "AUTO") return AUTO_REGION_CODE
        if (cleaned.length != 2 || !cleaned.all { it in 'A'..'Z' }) return AUTO_REGION_CODE
        return if (cleaned in PROFILES_BY_COUNTRY || cleaned in VALID_ISO_COUNTRIES) {
            cleaned
        } else {
            AUTO_REGION_CODE
        }
    }

    fun profileForCountry(countryCode: String?): PlayStoreRegionProfile {
        val normalized = normalizeRegionCode(countryCode)
        return PROFILES_BY_COUNTRY[normalized] ?: FALLBACK_PROFILE
    }

    fun localizedDisplayName(countryCode: String, displayLocale: Locale = Locale.getDefault()): String {
        val normalized = normalizeRegionCode(countryCode)
        if (normalized.isEmpty()) return ""
        return runCatching {
            Locale.Builder().setRegion(normalized).build().getDisplayCountry(displayLocale)
        }.getOrDefault(normalized).ifBlank { normalized }
    }
}
