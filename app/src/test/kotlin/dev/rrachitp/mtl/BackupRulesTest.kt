package dev.rrachitp.mtl

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.xmlpull.v1.XmlPullParser

/** M07.key.backup (ROADMAP M07 AC): the encrypted key file is never part of a backup or a move to a new phone. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class BackupRulesTest {
    @Test
    fun cloudBackupAndDeviceTransferLeaveEverythingOut() {
        val xml = ApplicationProvider.getApplicationContext<android.content.Context>().resources.getXml(R.xml.data_extraction_rules)
        val excluded = mutableMapOf<String, MutableSet<String>>()
        var section = ""
        while (xml.next() != XmlPullParser.END_DOCUMENT) {
            if (xml.eventType != XmlPullParser.START_TAG) continue
            when (xml.name) {
                "cloud-backup", "device-transfer" -> section = xml.name
                "exclude" -> if (xml.getAttributeValue(null, "path") == ".") excluded.getOrPut(section) { mutableSetOf() } += xml.getAttributeValue(null, "domain")
                "include" -> throw AssertionError("nothing may be included: ${xml.getAttributeValue(null, "domain")}")
            }
        }
        val all = setOf("file", "database", "sharedpref", "root")
        assertThat(excluded).containsExactly("cloud-backup", all, "device-transfer", all)
    }
}
