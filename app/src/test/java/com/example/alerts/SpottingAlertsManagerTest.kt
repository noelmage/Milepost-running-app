package com.example.alerts

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import androidx.test.core.app.ApplicationProvider
import com.example.domain.CheerPlan
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SpottingAlertsManagerTest {
    @Test
    fun testAlertRespectsNotificationPermission() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val notifications = requireNotNull(app.getSystemService(NotificationManager::class.java))
        val plan = CheerPlan(raceName = "Test race")

        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        assertFalse(SpottingAlertsManager.sendTestAlert(app, plan, null))
        assertTrue(notifications.activeNotifications.none { it.id == 9991 })

        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        assertTrue(SpottingAlertsManager.sendTestAlert(app, plan, null))
        assertTrue(notifications.activeNotifications.any { it.id == 9991 })
    }
}
