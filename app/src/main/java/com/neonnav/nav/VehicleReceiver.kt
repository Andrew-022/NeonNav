package com.neonnav.nav

import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.IntentCompat

/**
 * Se conecta o se desconecta un dispositivo Bluetooth. Es de los pocos avisos que Android manda también
 * con la app cerrada; solo llegan con el permiso de dispositivos cercanos (se pide al añadir un vehículo).
 */
class VehicleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // Son avisos del sistema: otra app no puede mandarlos, y con cualquier otra acción no se hace nada.
        val connected = when (intent.action) {
            BluetoothDevice.ACTION_ACL_CONNECTED -> true
            BluetoothDevice.ACTION_ACL_DISCONNECTED -> false
            else -> return
        }
        val device = IntentCompat.getParcelableExtra(intent, BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java) ?: return
        // El enlace viene desde Android 13; antes no se distinguen y todo cuenta como el normal.
        val le = intent.getIntExtra(BluetoothDevice.EXTRA_TRANSPORT, BluetoothDevice.TRANSPORT_AUTO) == BluetoothDevice.TRANSPORT_LE
        val link = if (le) VehicleTracker.LINK_LE else VehicleTracker.LINK_CLASSIC
        if (connected) VehicleTracker.connected(device.address, link) else VehicleTracker.disconnected(device.address, link)
    }
}
