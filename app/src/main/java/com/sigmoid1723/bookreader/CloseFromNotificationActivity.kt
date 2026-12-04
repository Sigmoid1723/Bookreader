package com.sigmoid1723.bookreader

import android.app.Activity
import android.content.Intent
import android.os.Bundle

/** Lets System UI collapse the shade as part of launching the notification action. */
class CloseFromNotificationActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        startService(Intent(this, ReadAloudService::class.java).setAction(ReadAloudService.ACTION_CLOSE_APP))
        finish()
    }
}
