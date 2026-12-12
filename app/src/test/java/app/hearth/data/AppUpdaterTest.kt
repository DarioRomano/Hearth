package app.hearth.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Updates come from Hearth's own releases only. */
class AppUpdaterTest {
    @Test fun `only Hearth's releases on GitHub are trusted`() {
        assertTrue(AppUpdater.trusted("https://github.com/DarioRomano/Hearth/releases/download/v1.3.1/hearth-1.3.1.apk"))
        assertFalse(AppUpdater.trusted("http://github.com/DarioRomano/Hearth/releases/download/v1.3.1/hearth-1.3.1.apk"))
        assertFalse(AppUpdater.trusted("https://github.com/someone/Hearth/releases/download/v1.3.1/hearth.apk"))
        assertFalse(AppUpdater.trusted("https://github.com.evil.example/DarioRomano/Hearth/releases/download/x.apk"))
        assertFalse(AppUpdater.trusted(""))
    }
}
