import android.content.SharedPreferences
import android.net.Uri
import io.github.sreepv43.streamhub.update.GitHubAsset
import io.github.sreepv43.streamhub.update.GitHubRelease
import io.github.sreepv43.streamhub.update.UpdateCheck
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** The desktop's stand-ins for Android classes, as the shared app code relies on them. */
class StandInsTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun `preferences survive a restart`() {
        val file = File(folder.root, "settings.json")
        SharedPreferences(file).edit().putString("a", "x").putInt("b", 3).putFloat("c", 1.5f).putBoolean("d", true).apply()
        SharedPreferences.flushAll()
        val again = SharedPreferences(file)
        assertEquals("x", again.getString("a", null))
        assertEquals(3, again.getInt("b", 0))
        assertEquals(1.5f, again.getFloat("c", 0f))
        assertEquals(true, again.getBoolean("d", false))
        again.edit().clear().putInt("e", 1).apply()
        assertFalse(again.contains("a"))
        assertEquals(1, again.getInt("e", 0))
    }

    @Test fun `a damaged preferences file falls back to the previous version`() {
        val file = File(folder.root, "settings.json")
        val prefs = SharedPreferences(file)
        for (value in 1..2) {
            prefs.edit().putInt("n", value).apply()
            SharedPreferences.flushAll()
        }
        file.writeText("{\"n\": ")
        assertEquals(1, SharedPreferences(file).getInt("n", 0))
    }

    @Test fun `file addresses lead back to the file`() {
        val file = File(folder.root, "A film (2020) é & more.mkv").apply { writeText("") }
        assertEquals(file.canonicalFile, Uri.parse(Uri.fromFile(file).toString()).toFile()?.canonicalFile)
        assertNull(Uri.parse("https://example.com/a.mkv").toFile())
        assertEquals("a%20b%26c", Uri.encode("a b&c"))
    }

    @Test fun `updates only offer a newer release that has the installer`() {
        val release = GitHubRelease("build-12", listOf(GitHubAsset("app.apk", "https://x/app.apk"), GitHubAsset("streamhub-windows.exe", "https://x/w.exe")))
        assertEquals("https://x/w.exe", UpdateCheck.pickNamed(release, "streamhub-windows.exe", 11)?.apkUrl)
        assertNull(UpdateCheck.pickNamed(release, "streamhub-windows.exe", 12))
        assertNull(UpdateCheck.pickNamed(release, "missing.exe", 11))
    }
}
