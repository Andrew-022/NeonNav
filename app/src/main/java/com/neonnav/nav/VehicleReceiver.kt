package com.neonnav.nav

import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.IntentCompat

/**
 * Se desconecta un dispositivo Bluetooth: es de los pocos avisos que Android manda también con la app cerrada,
 * y para eso está en el manifiesto. Que se conecta, solo le llega con NeonNav en marcha (VehicleTracker).
 * Hace falta el permiso de dispositivos cercanos, que se pide al añadir un vehículo.
 */
class VehicleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // Son avisos del sistema: otra app no puede mandarlos, y con cualquier otra acción no se hace nada.
        val device = IntentCompat.getParcelableExtra(intent, BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java) ?: return
        when (intent.action) {
            BluetoothDevice.ACTION_ACL_CONNECTED -> VehicleTracker.connected(device.address)
            BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                // Cuál de sus enlaces ha sido: viene desde Android 13; antes no se sabe.
                val link = intent.getIntExtra(BluetoothDevice.EXTRA_TRANSPORT, BluetoothDevice.TRANSPORT_AUTO)
                VehicleTracker.disconnected(device.address, audio = link == BluetoothDevice.TRANSPORT_BREDR)
            }
        }
    }
}
