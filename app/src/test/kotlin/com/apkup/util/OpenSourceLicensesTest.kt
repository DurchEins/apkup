package com.apkup.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenSourceLicensesTest {

	@Test
	fun `parseThirdPartyNoticesJson parses entries and handles empty input`() {
		assertTrue(parseThirdPartyNoticesJson("").isEmpty())
		val sample = """
			[
			  {
			    "coordinate": "com.squareup.okhttp3:okhttp",
			    "name": "OkHttp",
			    "version": "5.5.1",
			    "licenseName": "Apache-2.0",
			    "licenseUrl": "https://www.apache.org/licenses/LICENSE-2.0.txt",
			    "projectUrl": "https://square.github.io/okhttp/",
			    "notice": "Copyright Square, Inc."
			  }
			]
		""".trimIndent()
		val parsed = parseThirdPartyNoticesJson(sample)
		assertEquals(1, parsed.size)
		assertEquals("OkHttp", parsed[0].name)
		assertEquals("5.5.1", parsed[0].version)
		assertEquals("Apache-2.0", parsed[0].licenseName)
	}

	@Test
	fun `filterThirdPartyNotices filters by name coordinate or license`() {
		val list = listOf(
			ThirdPartyLibraryNotice("com.squareup.okhttp3:okhttp", "OkHttp", "5.5.1", "Apache-2.0", "", "", ""),
			ThirdPartyLibraryNotice("org.jsoup:jsoup", "jsoup", "1.24.1", "MIT", "", "", "")
		)
		assertEquals(2, filterThirdPartyNotices(list, "").size)
		assertEquals(1, filterThirdPartyNotices(list, "MIT").size)
		assertEquals("jsoup", filterThirdPartyNotices(list, "org.jsoup").first().name)
	}
}
