package pl.ktotaniej

import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import pl.ktotaniej.update.ApkInspector
import pl.ktotaniej.update.ApkMeta
import pl.ktotaniej.update.AppUpdater
import pl.ktotaniej.update.DownloadState
import pl.ktotaniej.update.UpdateInfo
import pl.ktotaniej.update.UpdateProblem
import pl.ktotaniej.update.UpdateStore
import java.io.File

/** Aktualizacje z GitHub Releases – bez sieci (podrobiony serwer), bez telefonu (podrobiony PackageManager). */
class UpdateTest {
    @get:Rule val tmp = TemporaryFolder()

    private val cert = "a".repeat(64)
    private val otherCert = "b".repeat(64)
    private val apkBytes = ByteArray(5000) { (it % 251).toByte() }
    private val apkSha = AppUpdater.sha256(apkBytes)
    private val apkUrl = "https://github.com/Yevheniimakhota/KtoTanej/releases/download/v1.0.123/KtoTaniej.apk"

    private fun versionJson(
        code: Int = 124, sha: String = apkSha, size: Int = apkBytes.size, minSdk: Int = 26, certSha: String? = cert,
        extra: String = "",
    ) = """
        {"versionCode": $code, "versionName": "1.0.${code - 1}", "apkUrl": "$apkUrl", "sha256": "$sha",
         "size": $size, "minSdk": $minSdk, ${certSha?.let { "\"certSha256\": \"$it\"," } ?: ""}
         "notes": "- Poprawka cen\n- Nowy baner" $extra}
    """.trimIndent()

    private class MemoryStore : UpdateStore {
        override var lastCheck = 0L
        override var cachedInfo: String? = null
        override var lastRunVersion = 0
        override var notifiedVersion = 0
    }

    private class FakeInspector(
        var meta: ApkMeta? = null,
        var installed: Set<String> = emptySet(),
    ) : ApkInspector {
        override fun inspect(file: File) = meta
        override fun installedCertSha256() = installed
    }

    /** Serwer: version.json i APK; liczy zapytania. */
    private inner class FakeServer(var json: String = versionJson(), var apk: ByteArray = apkBytes) {
        var versionRequests = 0
        var apkRequests = 0
        val client: OkHttpClient = OkHttpClient.Builder().addInterceptor { chain ->
            val url = chain.request().url.toString()
            val body = if (url.endsWith("version.json")) {
                versionRequests++
                json.toByteArray()
            } else {
                apkRequests++
                apk
            }
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(body.toResponseBody("application/octet-stream".toMediaType())).build()
        }.build()
    }

    private fun updater(
        server: FakeServer,
        store: UpdateStore = MemoryStore(),
        inspector: ApkInspector = FakeInspector(ApkMeta("pl.ktotaniej", 124, setOf(cert)), setOf(cert)),
        clock: () -> Long = { 1_000_000L },
        unmetered: Boolean = true,
        installed: Int = 100,
        dir: File = tmp.newFolder(),
    ) = AppUpdater(
        client = server.client,
        url = "https://github.com/Yevheniimakhota/KtoTanej/releases/latest/download/version.json",
        store = store, inspector = inspector, dir = dir, packageName = "pl.ktotaniej",
        versionCode = installed, sdk = 34, clock = clock, unmetered = { unmetered },
    )

    @Test
    fun parsesVersionJsonWithExtraAndMissingFields() {
        val full = UpdateInfo.parse(versionJson(extra = ""","buildTime": "2026-12-13", "channel": {"x": 1}"""))!!
        assertEquals(124, full.versionCode)
        assertEquals("1.0.123", full.versionName)
        assertEquals(apkSha, full.sha256)
        assertEquals(cert, full.certSha256)
        assertEquals("- Poprawka cen\n- Nowy baner", full.notes)
        // bez pól nieobowiązkowych
        val minimal = UpdateInfo.parse(
            """{"versionCode": 5, "versionName": "1.0.4", "apkUrl": "$apkUrl", "sha256": "$apkSha", "size": 10}""",
        )!!
        assertNull(minimal.certSha256)
        assertEquals("", minimal.notes)
        assertEquals(1, minimal.minSdk)
        // zapis z apksigner („AB:CD…”) i wielkie litery – to samo
        val colons = apkSha.uppercase().chunked(2).joinToString(":")
        assertEquals(apkSha, UpdateInfo.parse(versionJson(sha = colons))!!.sha256)
        // brak sumy kontrolnej, adres bez https, zły rozmiar, uszkodzony JSON – nie instalujemy
        assertNull(UpdateInfo.parse("""{"versionCode": 5, "versionName": "1.0.4", "apkUrl": "$apkUrl", "size": 10}"""))
        assertNull(UpdateInfo.parse(versionJson().replace("https://", "http://")))
        assertNull(UpdateInfo.parse(versionJson(size = 0)))
        assertNull(UpdateInfo.parse(versionJson(sha = "1234")))
        assertNull(UpdateInfo.parse("{\"versionCode\": "))
    }

    @Test
    fun newerVersionNeedsHigherCodeAndSupportedAndroid() {
        val info = UpdateInfo.parse(versionJson(code = 124, minSdk = 26))!!
        assertTrue(info.isNewerThan(installed = 123, sdk = 26))
        assertFalse(info.isNewerThan(installed = 124, sdk = 34))
        assertFalse(info.isNewerThan(installed = 130, sdk = 34))
        assertFalse(UpdateInfo.parse(versionJson(minSdk = 35))!!.isNewerThan(installed = 1, sdk = 34))
    }

    @Test
    fun skippedVersionIsNotOfferedButNextOneIs() = runBlocking {
        val u = updater(FakeServer())
        val info = u.check(force = true)!!
        assertTrue(u.shouldOffer(info, skipped = 0))
        assertFalse(u.shouldOffer(info, skipped = 124))
        assertTrue(u.shouldOffer(UpdateInfo.parse(versionJson(code = 125))!!, skipped = 124))
    }

    @Test
    fun checksAtMostEverySixHoursUnlessForced() = runBlocking {
        var now = 10_000_000L
        val server = FakeServer()
        val u = updater(server, clock = { now })
        assertEquals(124, u.check()?.versionCode)
        now += 60 * 60 * 1000L // godzina później – bez zapytania, wynik z pamięci
        assertEquals(124, u.check()?.versionCode)
        assertEquals(1, server.versionRequests)
        now += AppUpdater.CHECK_INTERVAL_MS
        server.json = versionJson(code = 125)
        assertEquals(125, u.check()?.versionCode)
        assertEquals(2, server.versionRequests)
        // „Sprawdź teraz” zawsze pyta serwer
        u.check(force = true)
        assertEquals(3, server.versionRequests)
        // ta sama wersja co zainstalowana – nic nowego
        server.json = versionJson(code = 100)
        assertNull(u.check(force = true))
    }

    @Test
    fun cachedCheckSurvivesRestart() = runBlocking {
        val store = MemoryStore()
        val server = FakeServer()
        updater(server, store).check()
        val again = updater(server, store)
        assertEquals(124, again.available.value?.versionCode)
        assertEquals(124, again.check()?.versionCode)
        assertEquals(1, server.versionRequests)
    }

    @Test
    fun verifiedDownloadIsReady() = runBlocking {
        val u = updater(FakeServer())
        val state = u.download(u.check(force = true)!!, wifiOnly = false)
        assertTrue(state.toString(), state is DownloadState.Ready)
        val file = (state as DownloadState.Ready).file
        assertEquals("KtoTaniej-124.apk", file.name)
        assertEquals(apkSha, AppUpdater.sha256(file))
        assertFalse(File(file.parentFile, file.name + ".part").exists())
    }

    @Test
    fun checksumMismatchIsRejectedAndFileDeleted() = runBlocking {
        val server = FakeServer(apk = apkBytes.copyOf().also { it[10] = (it[10] + 1).toByte() })
        val dir = tmp.newFolder()
        val u = updater(server, dir = dir)
        val state = u.download(u.check(force = true)!!, wifiOnly = false)
        assertEquals(UpdateProblem.BAD_FILE, (state as DownloadState.Failed).problem)
        assertTrue(dir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun sizeMismatchIsRejected() = runBlocking {
        val server = FakeServer(apk = apkBytes + byteArrayOf(1, 2, 3))
        val dir = tmp.newFolder()
        val u = updater(server, dir = dir)
        val state = u.download(u.check(force = true)!!, wifiOnly = false)
        assertEquals(UpdateProblem.BAD_FILE, (state as DownloadState.Failed).problem)
        assertTrue(dir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun differentSigningCertificateIsRejected() = runBlocking {
        // version.json bez certyfikatu – różnicę widać dopiero w pobranym pliku
        val inspector = FakeInspector(ApkMeta("pl.ktotaniej", 124, setOf(otherCert)), setOf(cert))
        val dir = tmp.newFolder()
        val u = updater(FakeServer(json = versionJson(certSha = null)), inspector = inspector, dir = dir)
        val state = u.download(u.check(force = true)!!, wifiOnly = false)
        assertEquals(UpdateProblem.WRONG_SIGNATURE, (state as DownloadState.Failed).problem)
        assertTrue(dir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun certificateFromVersionJsonWarnsBeforeDownload() = runBlocking {
        val server = FakeServer(json = versionJson(certSha = otherCert))
        val u = updater(server)
        val info = u.check(force = true)!!
        assertEquals(false, u.signatureMatches(info))
        val state = u.download(info, wifiOnly = false)
        assertEquals(UpdateProblem.WRONG_SIGNATURE, (state as DownloadState.Failed).problem)
        assertEquals(0, server.apkRequests)
        assertEquals(true, updater(FakeServer()).let { it.signatureMatches(it.check(force = true)!!) })
    }

    @Test
    fun otherPackageOrOlderVersionIsRejected() = runBlocking {
        val inspector = FakeInspector(ApkMeta("pl.inna.aplikacja", 124, setOf(cert)), setOf(cert))
        val u1 = updater(FakeServer(), inspector = inspector)
        assertEquals(UpdateProblem.WRONG_PACKAGE, (u1.download(u1.check(force = true)!!, false) as DownloadState.Failed).problem)
        inspector.meta = ApkMeta("pl.ktotaniej", 100, setOf(cert))
        val u2 = updater(FakeServer(), inspector = inspector)
        assertEquals(UpdateProblem.NOT_NEWER, (u2.download(u2.check(force = true)!!, false) as DownloadState.Failed).problem)
    }

    @Test
    fun wifiOnlyDoesNotDownloadOnMobileData() = runBlocking {
        val server = FakeServer()
        val u = updater(server, unmetered = false)
        val info = u.check(force = true)!!
        assertEquals(UpdateProblem.WIFI_ONLY, (u.download(info, wifiOnly = true) as DownloadState.Failed).problem)
        assertEquals(0, server.apkRequests)
        assertTrue(u.download(info, wifiOnly = false) is DownloadState.Ready)
    }

    @Test
    fun afterUpdateNotesAreShownOnceAndDownloadsRemoved() = runBlocking {
        val store = MemoryStore()
        val dir = tmp.newFolder()
        // pierwsza instalacja – bez komunikatu
        assertNull(updater(FakeServer(), store, installed = 123, dir = dir).onAppStart())
        val old = updater(FakeServer(), store, installed = 123, dir = dir)
        assertTrue(old.download(old.check(force = true)!!, false) is DownloadState.Ready)
        assertTrue(dir.listFiles().orEmpty().isNotEmpty())
        // po aktualizacji do 124
        val updated = updater(FakeServer(), store, installed = 124, dir = dir)
        assertEquals("- Poprawka cen\n- Nowy baner", updated.onAppStart())
        assertFalse(dir.exists())
        assertNull(updater(FakeServer(), store, installed = 124, dir = dir).onAppStart())
        assertNotNull(store.cachedInfo)
    }
}
