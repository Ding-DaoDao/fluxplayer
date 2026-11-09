package com.fluxplayer.app.core.data.guangya

import com.fluxplayer.app.core.data.cloud.CloudAccountStore
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertThrows
import org.junit.Test

class GuangyaAccountBackupTest {
    private fun backup(providers: Set<String>): String {
        val rows = providers.map { provider ->
            JSONObject().put("provider", provider)
                .put("state", JSONObject().put("active", "legacy").put("accounts",
                    JSONArray().put(JSONObject().put("id", "legacy").put("name", "默认账号"))))
                .put("profiles", JSONArray().put(JSONObject().put("id", "legacy").put("values", JSONArray())))
        }
        return JSONObject().put("version", 1).put("platforms", JSONArray(rows)).toString()
    }

    @Test fun acceptsCurrentAndLegacySixProviderBackups() {
        CloudAccountStore.validateData(backup(CloudAccountStore.providers))
        CloudAccountStore.validateData(backup(CloudAccountStore.providers - setOf("guangya", "pan115", "xunlei")))
        CloudAccountStore.validateData(backup(CloudAccountStore.providers - setOf("pan115", "xunlei")))
    }

    @Test fun rejectsBackupMissingAnOriginalProvider() {
        assertThrows(IllegalArgumentException::class.java) {
            CloudAccountStore.validateData(backup(CloudAccountStore.providers - "quark"))
        }
    }
}
