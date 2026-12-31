package com.apkup

import com.apkup.repository.RepoMappingManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class RepoMappingUrlNormalizationTest {

    @Test
    fun `parseRepoUrlStatic normalizes www gitlab and codeberg hosts, gitlab releases subpaths without dash, and gitea hosts`() {
        val wwwGitLab = RepoMappingManager.parseRepoUrlStatic("https://www.gitlab.com/AuroraOSS/AuroraStore.git")
        assertNotNull(wwwGitLab)
        assertEquals("gitlab", wwwGitLab!!.type)
        assertEquals("gitlab.com", wwwGitLab.host)
        assertEquals("AuroraOSS/AuroraStore", wwwGitLab.repo)

        val wwwCodeberg = RepoMappingManager.parseRepoUrlStatic("https://www.codeberg.org/Freeyourgadget/Gadgetbridge.git")
        assertNotNull(wwwCodeberg)
        assertEquals("codeberg", wwwCodeberg!!.type)
        assertEquals("codeberg.org", wwwCodeberg.host)
        assertEquals("Freeyourgadget/Gadgetbridge", wwwCodeberg.repo)

        val gitlabReleasesNoDash = RepoMappingManager.parseRepoUrlStatic(
            "https://gitlab.com/org/team/project/releases"
        )
        assertNotNull(gitlabReleasesNoDash)
        assertEquals("gitlab", gitlabReleasesNoDash!!.type)
        assertEquals("gitlab.com", gitlabReleasesNoDash.host)
        assertEquals("org/team/project", gitlabReleasesNoDash.repo)

        val giteaHost = RepoMappingManager.parseRepoUrlStatic("https://gitea.example.org/alice/cool-app.git")
        assertNotNull(giteaHost)
        assertEquals("codeberg", giteaHost!!.type)
        assertEquals("gitea.example.org", giteaHost.host)
        assertEquals("alice/cool-app", giteaHost.repo)
    }

    @Test
    fun `parseRepoUrlStatic enforces self-hosted LAN fallback without hintSource and rejects credentials or disallowed ports`() {
        // Generic self-hosted LAN URL without hintSource defaults to GitLab only when allowLanHosts = true
        assertNull(
            RepoMappingManager.parseRepoUrlStatic(
                input = "https://192.168.1.50:8443/internal/mobile-app",
                allowLanHosts = false
            )
        )
        val lanDefaultGitLab = RepoMappingManager.parseRepoUrlStatic(
            input = "https://192.168.1.50:8443/internal/mobile-app",
            allowLanHosts = true,
            hintSource = null
        )
        assertNotNull(lanDefaultGitLab)
        assertEquals("gitlab", lanDefaultGitLab!!.type)
        assertEquals("192.168.1.50", lanDefaultGitLab.host)
        assertEquals(8443, lanDefaultGitLab.port)
        assertEquals("internal/mobile-app", lanDefaultGitLab.repo)

        // Port 443 on LAN normalizes customPort to null
        val lanDefault443 = RepoMappingManager.parseRepoUrlStatic(
            input = "https://192.168.1.50:443/internal/mobile-app",
            allowLanHosts = true
        )
        assertNotNull(lanDefault443)
        assertNull(lanDefault443!!.port)

        // Embedded userInfo credentials and custom ports on public non-LAN mode are rejected
        assertNull(RepoMappingManager.parseRepoUrlStatic("https://user:secret@gitlab.com/org/app", allowLanHosts = true))
        assertNull(RepoMappingManager.parseRepoUrlStatic("https://token@codeberg.org/org/app", allowLanHosts = false))
        assertNull(RepoMappingManager.parseRepoUrlStatic("https://gitlab.com:8443/org/app", allowLanHosts = false))
        assertNull(RepoMappingManager.parseRepoUrlStatic("http://gitlab.com/org/app", allowLanHosts = true))
    }
}
