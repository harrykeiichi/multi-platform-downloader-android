package com.local.multiplatformdownloader

import com.local.multiplatformdownloader.core.compat.ProductIdentity
import com.local.multiplatformdownloader.core.settings.AppSettings
import com.local.multiplatformdownloader.core.settings.FolderManagementMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class V11UpgradeContractTest {
    @Test
    fun candidateKeepsCustomIdentityAndUpgradeVersion() {
        // 1.0.2 正式版 versionCode 係 50；保留 App ID 同原有預設目錄，先可以原位升級。
        assertEquals("com.harrykeiichi.multiplatformdownloader.custom", BuildConfig.APPLICATION_ID)
        assertEquals("1.1.0", BuildConfig.VERSION_NAME)
        assertTrue(BuildConfig.VERSION_CODE > 50)
        assertEquals("MultiPlatformDownloaderCustom", ProductIdentity.DEFAULT_DOWNLOAD_DIRECTORY)
        assertEquals(FolderManagementMode.AUTOMATIC, AppSettings().folderManagement)
    }
}
