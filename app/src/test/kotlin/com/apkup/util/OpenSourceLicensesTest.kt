package com.apkup.util

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class OpenSourceLicensesTest {

	@Before
	fun setUp() {
		OpenSourceLicensesLoader.clearCacheForTest()
	}

	@After
	fun tearDown() {
		OpenSourceLicensesLoader.clearCacheForTest()
	}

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

	@Test
	fun `loadThirdPartyNoticesWithLoader caches non-empty results and deduplicates concurrent loads`() = runBlocking {
		val calls = AtomicInteger(0)
		val sample = listOf(
			ThirdPartyLibraryNotice("com.squareup.okhttp3:okhttp", "OkHttp", "5.5.1", "Apache-2.0", "", "", "")
		)
		val results = (1..6).map {
			async {
				OpenSourceLicensesLoader.loadThirdPartyNoticesWithLoader {
					calls.incrementAndGet()
					sample
				}
			}
		}.awaitAll()

		assertEquals(1, calls.get())
		assertTrue(results.all { it == sample })
		assertEquals(sample, OpenSourceLicensesLoader.cachedThirdPartyNoticesOrNull())
	}

	@Test
	fun `loadThirdPartyNoticesWithLoader does not cache empty or failed loads`() = runBlocking {
		val calls = AtomicInteger(0)
		val first = OpenSourceLicensesLoader.loadThirdPartyNoticesWithLoader {
			calls.incrementAndGet()
			error("simulated asset IO failure")
		}
		assertTrue(first.isEmpty())
		assertNull(OpenSourceLicensesLoader.cachedThirdPartyNoticesOrNull())

		val second = OpenSourceLicensesLoader.loadThirdPartyNoticesWithLoader {
			calls.incrementAndGet()
			emptyList()
		}
		assertTrue(second.isEmpty())
		assertNull(OpenSourceLicensesLoader.cachedThirdPartyNoticesOrNull())
		assertEquals(2, calls.get())
	}

	@Test
	fun `loadProjectGplTextWithLoader caches non-blank text and ignores blank or failed loads`() = runBlocking {
		val calls = AtomicInteger(0)
		val failed = OpenSourceLicensesLoader.loadProjectGplTextWithLoader {
			calls.incrementAndGet()
			error("disk read failed")
		}
		assertEquals("", failed)
		assertNull(OpenSourceLicensesLoader.cachedProjectGplTextOrNull())

		val loaded1 = OpenSourceLicensesLoader.loadProjectGplTextWithLoader {
			calls.incrementAndGet()
			"GNU GENERAL PUBLIC LICENSE"
		}
		val loaded2 = OpenSourceLicensesLoader.loadProjectGplTextWithLoader {
			calls.incrementAndGet()
			"SHOULD NOT BE CALLED"
		}
		assertEquals("GNU GENERAL PUBLIC LICENSE", loaded1)
		assertEquals("GNU GENERAL PUBLIC LICENSE", loaded2)
		assertEquals(2, calls.get())
	}
}
