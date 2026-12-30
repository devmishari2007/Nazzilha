package io.github.motalim_ai.zajil.downloads

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StatusSaveTest {
    @Test
    fun statuses_folder_is_recognised_in_both_languages() {
        assertTrue(StatusSave.isStatusPath("Download/Nazzilha/حالات واتساب"))
        assertTrue(StatusSave.isStatusPath("Download/Nazzilha/WhatsApp Statuses/"))
        assertFalse(StatusSave.isStatusPath("Download/Nazzilha/فيديوهات"))
        assertFalse(StatusSave.isStatusPath("Download/Nazzilha/Videos"))
        assertFalse(StatusSave.isStatusPath(""))
    }

    @Test
    fun type_folders_are_recognised_in_both_languages() {
        for (name in listOf("فيديوهات", "صوت", "صور", "تطبيقات", "ملفات", "أخرى")) {
            assertTrue(name, FolderNames.isTypeFolder(name))
        }
        for (name in listOf("Videos", "Audio", "Images", "Apps", "Files", "Other", "videos")) {
            assertTrue(name, FolderNames.isTypeFolder(name))
        }
        assertFalse(FolderNames.isTypeFolder("حالات واتساب"))
        assertFalse(FolderNames.isTypeFolder("My Stuff"))
    }

    @Test
    fun same_content_hashes_the_same_so_a_status_is_not_saved_twice() {
        val a = File.createTempFile("status-a", ".mp4").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        val b = File.createTempFile("status-b", ".mp4").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        val c = File.createTempFile("status-c", ".mp4").apply { writeBytes(byteArrayOf(9, 9, 9)) }
        try {
            assertEquals(StatusSave.sha256(a), StatusSave.sha256(b))
            assertFalse(StatusSave.sha256(a) == StatusSave.sha256(c))
        } finally {
            a.delete(); b.delete(); c.delete()
        }
    }

    @Test
    fun a_fresh_install_has_not_onboarded_and_no_language_yet() {
        val prefs = Prefs()
        assertFalse(prefs.onboardingDone)
        assertEquals("", prefs.appLanguage)
    }
}
