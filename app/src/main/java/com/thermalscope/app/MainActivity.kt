package com.thermalscope.app

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color as AndroidColor
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.thermalscope.app.ui.AppScreen
import com.thermalscope.app.ui.LocalLocalizedContext
import com.thermalscope.app.ui.ThermalViewModel
import com.thermalscope.app.ui.localizedContext
import com.thermalscope.app.ui.screens.GalleryScreen
import com.thermalscope.app.ui.screens.LiveThermalScreen
import com.thermalscope.app.ui.theme.ThermalBg
import com.thermalscope.app.ui.theme.ThermalScopeTheme
import com.thermalscope.app.ui.theme.ThermalTextPrimary

class MainActivity : ComponentActivity() {

    companion object {
        private const val ACTION_USB_PERMISSION = "com.thermalscope.app.USB_PERMISSION"
    }

    private val viewModel: ThermalViewModel by viewModels()
    private lateinit var usbManager: UsbManager

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val device: UsbDevice? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
            }

            when (intent.action) {
                ACTION_USB_PERMISSION -> {
                    val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                    if (granted && device != null) {
                        viewModel.onUsbDeviceReady(device)
                    } else {
                        viewModel.driver.log("USB permission denied by user")
                        viewModel.showBannerRes(R.string.msg_usb_permission_denied)
                    }
                }
                UsbManager.ACTION_USB_DEVICE_ATTACHED -> {
                    if (device != null && viewModel.driver.isSupportedDevice(device)) {
                        requestOrConnect(device)
                    }
                }
                UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                    if (device != null) {
                        viewModel.onUsbDetached(device)
                    }
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
        )
        usbManager = getSystemService(Context.USB_SERVICE) as UsbManager

        registerUsbReceiver()
        scanAndConnectUsb(silentIfNone = true)

        setContent {
            ThermalScopeTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = ThermalBg,
                    contentColor = ThermalTextPrimary
                ) {
                    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
                    val localizedCtx = remember(uiState.language) {
                        this@MainActivity.localizedContext(uiState.language)
                    }
                    CompositionLocalProvider(LocalLocalizedContext provides localizedCtx) {
                        AnimatedContent(
                            targetState = uiState.currentScreen,
                            transitionSpec = {
                                if (targetState == AppScreen.GALLERY) {
                                    (slideInHorizontally { it / 4 } + fadeIn()) togetherWith
                                        (slideOutHorizontally { -it / 4 } + fadeOut())
                                } else {
                                    (slideInHorizontally { -it / 4 } + fadeIn()) togetherWith
                                        (slideOutHorizontally { it / 4 } + fadeOut())
                                }
                            },
                            label = "screen_transition"
                        ) { screen ->
                            when (screen) {
                                AppScreen.LIVE -> LiveThermalScreen(
                                    uiState = uiState,
                                    viewModel = viewModel,
                                    onScanUsb = { scanAndConnectUsb(silentIfNone = false) }
                                )
                                AppScreen.GALLERY -> GalleryScreen(
                                    photos = uiState.galleryPhotos,
                                    onBack = { viewModel.navigateTo(AppScreen.LIVE) },
                                    onDelete = { photo, onNeedsApproval ->
                                        viewModel.deletePhoto(photo, onNeedsApproval)
                                    },
                                    onRefresh = viewModel::refreshGallery
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == UsbManager.ACTION_USB_DEVICE_ATTACHED) {
            val device: UsbDevice? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
            }
            if (device != null && viewModel.driver.isSupportedDevice(device)) {
                requestOrConnect(device)
            }
        }
    }

    private fun registerUsbReceiver() {
        val filter = IntentFilter().apply {
            addAction(ACTION_USB_PERMISSION)
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        ContextCompat.registerReceiver(
            this,
            usbReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
    }

    private fun scanAndConnectUsb(silentIfNone: Boolean) {
        val devices = viewModel.driver.findConnectedCameras()
        if (devices.isEmpty()) {
            if (!silentIfNone) {
                viewModel.showBannerRes(R.string.msg_no_usb_device)
            }
            return
        }
        requestOrConnect(devices.first())
    }

    private fun requestOrConnect(device: UsbDevice) {
        if (viewModel.driver.hasPermission(device)) {
            viewModel.onUsbDeviceReady(device)
        } else {
            viewModel.driver.markRequestingPermission()
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            } else {
                PendingIntent.FLAG_UPDATE_CURRENT
            }
            val intent = Intent(ACTION_USB_PERMISSION).apply {
                setPackage(packageName)
            }
            val pendingIntent = PendingIntent.getBroadcast(this, 0, intent, flags)
            usbManager.requestPermission(device, pendingIntent)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        try {
            unregisterReceiver(usbReceiver)
        } catch (_: Exception) {
        }
    }
}
