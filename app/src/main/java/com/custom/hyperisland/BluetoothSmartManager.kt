package com.custom.hyperisland

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHeadset
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import androidx.core.content.ContextCompat
import kotlin.math.roundToInt

/**
 * 100% Offline Bluetooth Smart Manager:
 * 1. Immediately prioritizes connecting to the saved headphone MAC (default: CMF Buds 3C:B0:ED:BE:FE:42)
 *    when Bluetooth is toggled ON.
 * 2. Listens for ACL_CONNECTED, battery level changes, and vendor AT events to populate
 *    a sleek bottom card with live SoC and one-tap playback / unmute-to-35% actions.
 * 3. Runs a low-power Fast Pair BLE scan (0xFE2C, neverForLocation) for nearby unbonded headsets.
 */
class BluetoothSmartManager(private val context: Context) {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val cardManager = BottomCardManager(context)
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private val fastPairScanner = FastPairScanner(context) { device, modelName, rssi ->
        cardManager.showNearbyPairCard(modelName, rssi) {
            initiateBond(device)
        }
    }

    private var isRegistered = false
    private var lastConnectedCardMac: String? = null
    private var lastConnectedCardTime: Long = 0L

    private val stopScanRunnable = Runnable { fastPairScanner.stopScan() }

    private val btReceiver = object : BroadcastReceiver() {
        @SuppressLint("MissingPermission")
        override fun onReceive(ctx: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            when (action) {
                BluetoothAdapter.ACTION_STATE_CHANGED -> {
                    val state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
                    if (state == BluetoothAdapter.STATE_ON) {
                        prioritizeTargetHeadphone()
                        mainHandler.postDelayed({ prioritizeTargetHeadphone() }, 2000L)
                        startBoundedBleScan()
                    } else if (state == BluetoothAdapter.STATE_OFF) {
                        mainHandler.removeCallbacks(stopScanRunnable)
                        fastPairScanner.stopScan()
                        cardManager.dismiss()
                    }
                }

                BluetoothDevice.ACTION_ACL_CONNECTED -> {
                    val device = getParcelableDevice(intent) ?: return
                    if (!isAudioOrTargetDevice(device)) return

                    // Brief delay so battery/profile broadcasts can arrive before showing card
                    mainHandler.postDelayed({
                        showConnectedPopupForDevice(device)
                    }, 600L)
                }

                BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED -> {
                    val state = intent.getIntExtra(BluetoothProfile.EXTRA_STATE, -1)
                    if (state != BluetoothProfile.STATE_CONNECTED) return
                    val device = getParcelableDevice(intent) ?: return
                    if (!device.address.equals(getTargetMac(context), ignoreCase = true)) return

                    if (AudioPlayerService.hasLoadedQueue()) {
                        val vol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                        if (vol > 0) {
                            AudioPlayerService.resumePlayback()
                        } else {
                            val name = if (hasConnectPermission()) {
                                device.name?.takeIf { it.isNotBlank() } ?: getTargetName(context)
                            } else {
                                getTargetName(context)
                            }
                            cardManager.showVolumeZeroPill("$name Connected") {
                                val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                                val targetVol = (maxVol * 0.35f).roundToInt().coerceAtLeast(1)
                                audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, targetVol, 0)
                                AudioPlayerService.resumePlayback()
                            }
                        }
                    }
                }

                ACTION_BATTERY_LEVEL_CHANGED -> {
                    val device = getParcelableDevice(intent) ?: return
                    val level = intent.getIntExtra(EXTRA_BATTERY_LEVEL, -1)
                    if (level in 0..100) {
                        BluetoothBatteryResolver.updateOverall(device.address, level)
                    }
                }

                BluetoothHeadset.ACTION_VENDOR_SPECIFIC_HEADSET_EVENT -> {
                    val device = getParcelableDevice(intent) ?: return
                    val cmd = intent.getStringExtra(BluetoothHeadset.EXTRA_VENDOR_SPECIFIC_HEADSET_EVENT_CMD)
                    @Suppress("DEPRECATION")
                    val args = intent.extras?.get(BluetoothHeadset.EXTRA_VENDOR_SPECIFIC_HEADSET_EVENT_ARGS) as? Array<Any>
                    BluetoothBatteryResolver.parseVendorAtEvent(device.address, cmd, args)
                }
            }
        }
    }

    fun register() {
        if (isRegistered) return
        val filter = IntentFilter().apply {
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED)
            addAction(ACTION_BATTERY_LEVEL_CHANGED)
            addAction(BluetoothHeadset.ACTION_VENDOR_SPECIFIC_HEADSET_EVENT)
            addCategory(BluetoothHeadset.VENDOR_SPECIFIC_HEADSET_EVENT_COMPANY_ID_CATEGORY + ".76")
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(btReceiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            context.registerReceiver(btReceiver, filter)
        }
        isRegistered = true
    }

    fun unregister() {
        if (!isRegistered) return
        mainHandler.removeCallbacksAndMessages(null)
        fastPairScanner.stopScan()
        cardManager.dismiss()
        try {
            context.unregisterReceiver(btReceiver)
        } catch (_: Exception) {
        }
        isRegistered = false
    }

    @SuppressLint("MissingPermission")
    fun prioritizeTargetHeadphone(onFallbackOpenSettings: (() -> Unit)? = null) {
        if (!hasConnectPermission()) return
        val btManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager ?: return
        val adapter = btManager.adapter ?: return
        if (!adapter.isEnabled) return

        val targetMac = getTargetMac(context)
        val targetDevice = try {
            adapter.bondedDevices?.firstOrNull { it.address.equals(targetMac, ignoreCase = true) }
        } catch (_: SecurityException) {
            null
        } ?: run {
            onFallbackOpenSettings?.let { mainHandler.post(it) }
            return
        }

        connectProfile(adapter, targetDevice, BluetoothProfile.A2DP, onFallbackOpenSettings)
        connectProfile(adapter, targetDevice, BluetoothProfile.HEADSET, null)
    }

    @SuppressLint("MissingPermission")
    private fun connectProfile(
        adapter: BluetoothAdapter,
        device: BluetoothDevice,
        profileType: Int,
        onFallbackOpenSettings: (() -> Unit)?
    ) {
        adapter.getProfileProxy(context, object : BluetoothProfile.ServiceListener {
            override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                try {
                    val state = proxy.getConnectionState(device)
                    if (state != BluetoothProfile.STATE_CONNECTED &&
                        state != BluetoothProfile.STATE_CONNECTING
                    ) {
                        val connectMethod = proxy.javaClass.getMethod("connect", BluetoothDevice::class.java)
                        connectMethod.invoke(proxy, device)
                    }
                    try {
                        val activeMethod = proxy.javaClass.getMethod("setActiveDevice", BluetoothDevice::class.java)
                        activeMethod.invoke(proxy, device)
                    } catch (_: Exception) {
                    }
                } catch (_: Exception) {
                    onFallbackOpenSettings?.let { mainHandler.post(it) }
                } finally {
                    adapter.closeProfileProxy(profile, proxy)
                }
            }

            override fun onServiceDisconnected(profile: Int) {}
        }, profileType)
    }

    private fun startBoundedBleScan() {
        fastPairScanner.startScan()
        mainHandler.removeCallbacks(stopScanRunnable)
        mainHandler.postDelayed(stopScanRunnable, BLE_SCAN_WINDOW_MS)
    }

    @SuppressLint("MissingPermission")
    private fun showConnectedPopupForDevice(device: BluetoothDevice) {
        val now = System.currentTimeMillis()
        if (device.address.equals(lastConnectedCardMac, ignoreCase = true) &&
            now - lastConnectedCardTime < 5000L
        ) {
            return
        }
        lastConnectedCardMac = device.address
        lastConnectedCardTime = now

        val deviceName = if (hasConnectPermission()) {
            device.name?.takeIf { it.isNotBlank() } ?: getTargetName(context)
        } else {
            getTargetName(context)
        }
        val batterySummary = BluetoothBatteryResolver.formatSummary(
            BluetoothBatteryResolver.getBatteryInfo(device.address)
        )
        val isMuted = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) == 0

        cardManager.showConnectedCard(
            deviceName = deviceName,
            batterySummary = batterySummary,
            isMuted = isMuted,
            onPlayApp = { pkg -> playTargetApp(pkg) },
            onUnmuteAndPlay = { unmuteTo35AndPlay() }
        )
    }

    private fun unmuteTo35AndPlay() {
        val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val targetVol = (maxVol * 0.35f).roundToInt().coerceAtLeast(1)
        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, targetVol, 0)

        val controllers = MediaTokenListener.getActiveMediaControllers(context)
        val active = controllers.firstOrNull()
        if (active != null) {
            active.transportControls.play()
        } else {
            dispatchMediaPlayKey()
        }
    }

    private fun playTargetApp(packageName: String) {
        val controllers = MediaTokenListener.getActiveMediaControllers(context)
        val matching = controllers.firstOrNull { it.packageName == packageName }
        if (matching != null) {
            matching.transportControls.play()
            return
        }

        val launchIntent = context.packageManager.getLaunchIntentForPackage(packageName)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (launchIntent != null) {
            context.startActivity(launchIntent)
            if (packageName != context.packageName) {
                mainHandler.postDelayed({ dispatchMediaPlayKey() }, 900L)
            }
        }
    }

    private fun dispatchMediaPlayKey() {
        val down = KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY)
        val up = KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PLAY)
        audioManager.dispatchMediaKeyEvent(down)
        audioManager.dispatchMediaKeyEvent(up)
    }

    @SuppressLint("MissingPermission")
    private fun initiateBond(device: BluetoothDevice) {
        if (!hasConnectPermission()) return
        try {
            device.createBond()
        } catch (_: SecurityException) {
        }
    }

    @SuppressLint("MissingPermission")
    private fun isAudioOrTargetDevice(device: BluetoothDevice): Boolean {
        val targetMac = getTargetMac(context)
        if (device.address.equals(targetMac, ignoreCase = true)) return true
        if (!hasConnectPermission()) return false
        return device.bluetoothClass?.majorDeviceClass == BluetoothClass.Device.Major.AUDIO_VIDEO
    }

    @Suppress("DEPRECATION")
    private fun getParcelableDevice(intent: Intent): BluetoothDevice? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        } else {
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
        }
    }

    private fun hasConnectPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    companion object {
        const val DEFAULT_TARGET_MAC = "3C:B0:ED:BE:FE:42"
        const val DEFAULT_TARGET_NAME = "CMF Buds"

        private const val PREFS_NAME = "hyper_island_prefs"
        private const val KEY_TARGET_MAC = "target_bt_mac"
        private const val KEY_TARGET_NAME = "target_bt_name"

        private const val ACTION_BATTERY_LEVEL_CHANGED = "android.bluetooth.device.action.BATTERY_LEVEL_CHANGED"
        private const val EXTRA_BATTERY_LEVEL = "android.bluetooth.device.extra.BATTERY_LEVEL"
        private const val BLE_SCAN_WINDOW_MS = 20_000L

        fun getTargetMac(context: Context): String {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            return prefs.getString(KEY_TARGET_MAC, DEFAULT_TARGET_MAC) ?: DEFAULT_TARGET_MAC
        }

        fun getTargetName(context: Context): String {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            return prefs.getString(KEY_TARGET_NAME, DEFAULT_TARGET_NAME) ?: DEFAULT_TARGET_NAME
        }

        fun setTargetDevice(context: Context, mac: String, name: String) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_TARGET_MAC, mac.trim().uppercase())
                .putString(KEY_TARGET_NAME, name.trim().ifEmpty { DEFAULT_TARGET_NAME })
                .apply()
        }
    }
}
