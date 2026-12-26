package com.neonnav

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.DialogInterface
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.neonnav.databinding.ActivityVehicleBinding
import com.neonnav.databinding.ItemDeviceBinding
import com.neonnav.map.MapTheme
import com.neonnav.model.Vehicle
import com.neonnav.nav.NavEngine
import com.neonnav.nav.ParkedVehicle
import com.neonnav.nav.VehicleTracker
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Añadir otro vehículo o cambiar uno (Ajustes, «Vehículos»): si es una moto o un coche, su nombre y el
 * dispositivo Bluetooth, de los emparejados con el móvil, que dice cuándo te subes y cuándo te bajas.
 */
class VehicleActivity : AppCompatActivity() {

    private lateinit var b: ActivityVehicleBinding
    private var accent = Color.WHITE

    /** El que se está cambiando; null si es uno nuevo. */
    private var original: Vehicle? = null
    private var kind = Vehicle.Kind.MOTO

    // El dispositivo elegido.
    private var address: String? = null
    private var device = ""

    /** Lo que hace el botón de debajo de la lista, según lo que falte. */
    private var devicesAction: () -> Unit = {}

    private val bluetoothPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        // Denegado dos veces, Android ya no pregunta: solo se puede dar en los ajustes de la app.
        if (!granted && !shouldShowRequestPermissionRationale(Manifest.permission.BLUETOOTH_CONNECT)) permissionBlocked = true
        showDevices()
    }
    private var permissionBlocked = false

    private val enableBluetooth = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { showDevices() }

    /** Al guardar: los permisos sin los que no se podría apuntar (la ubicación) ni avisar. */
    private val lastPermissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        NavEngine.onPermissionsChanged()
        finish()
    }

    private val locationPermission = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        NavEngine.onPermissionsChanged()
        if (NavEngine.hasLocationPermission()) parkHere() else toast("Sin permiso de ubicación no sé dónde estás")
    }

    /** Se enciende o se apaga el Bluetooth, o se empareja otro dispositivo, con esta pantalla abierta. */
    private val bluetoothChanges = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = showDevices()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        b = ActivityVehicleBinding.inflate(layoutInflater)
        setContentView(b.root)
        ViewCompat.setOnApplyWindowInsetsListener(b.root) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime(),
            )
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        original = intent.getStringExtra(EXTRA_ID)?.let { NavEngine.vehicles.get(it) }
        val start = original
        kind = savedInstanceState?.getString("kind")?.let { Vehicle.Kind.valueOf(it) } ?: start?.kind ?: Vehicle.Kind.MOTO
        address = savedInstanceState?.getString("address") ?: start?.address
        device = savedInstanceState?.getString("device") ?: start?.device.orEmpty()
        if (savedInstanceState == null) b.name.setText(start?.name.orEmpty())
        if (start != null) b.title.setText(R.string.vehicle_edit)
        b.existing.isVisible = start != null

        b.btnBack.setOnClickListener { finish() }
        b.btnSave.setOnClickListener { save() }
        b.btnMoto.setOnClickListener { choose(Vehicle.Kind.MOTO) }
        b.btnCar.setOnClickListener { choose(Vehicle.Kind.CAR) }
        b.btnDevices.setOnClickListener { devicesAction() }
        b.btnHere.setOnClickListener { parkHere() }
        b.btnDelete.setOnClickListener { confirmDelete() }
        applyTheme(NavEngine.currentTheme())
        choose(kind)

        // Nada más entrar a añadir uno, el permiso para ver los dispositivos: sin él no se puede elegir.
        if (savedInstanceState == null && start == null && !canSeeDevices()) askBluetoothPermission()

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(NavEngine.vehicles.all, VehicleTracker.locating) { _, _ -> }.collect { showWhere() }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        val changes = IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED).apply { addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED) }
        // «Exported»: los avisos del Bluetooth no los manda el sistema en sí, sino la app de Bluetooth de Android.
        ContextCompat.registerReceiver(this, bluetoothChanges, changes, ContextCompat.RECEIVER_EXPORTED)
    }

    override fun onResume() {
        super.onResume()
        showDevices()
    }

    override fun onStop() {
        unregisterReceiver(bluetoothChanges)
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("kind", kind.name)
        outState.putString("address", address)
        outState.putString("device", device)
    }

    // ---------------------------------------------------------------- Qué es

    private fun choose(k: Vehicle.Kind) {
        kind = k
        for ((button, own) in listOf(b.btnMoto to Vehicle.Kind.MOTO, b.btnCar to Vehicle.Kind.CAR)) paintKind(button, own == k)
        b.nameBox.placeholderText = Vehicle.defaultName(k)
        val moto = k == Vehicle.Kind.MOTO
        b.deviceHelp.text = if (moto) {
            "Elige el que se conecta solo al móvil cuando vas en la moto, como el casco. Al conectarse, te has subido; al desconectarse, te has bajado."
        } else {
            "Elige el que se conecta solo al móvil cuando vas en ese coche, como el manos libres. Al conectarse, te has subido; al desconectarse, te has bajado. " +
                "(El coche con Android Auto no hace falta añadirlo: ya se apunta solo.)"
        }
        val (it, noted) = if (moto) "la" to "apuntada" else "lo" to "apuntado"
        // (Al añadir uno, el permiso para poner avisos se pide al guardar.)
        val noNotices = original != null && !NotificationManagerCompat.from(this).areNotificationsEnabled()
        b.howItWorks.text = "Si has abierto NeonNav durante el viaje, al bajarte apunta solo dónde $it dejas. " +
            "Si no, sale un aviso: con tocarlo queda $noted." +
            if (noNotices) " Ahora mismo NeonNav no puede poner avisos: actívalos en los ajustes de Android." else ""
    }

    private fun paintKind(button: MaterialButton, on: Boolean) {
        val ink = if (on) SettingsStyle.onAccent(accent) else Color.WHITE
        button.backgroundTintList = ColorStateList.valueOf(if (on) accent else Color.TRANSPARENT)
        button.strokeColor = ColorStateList.valueOf(if (on) accent else Color.argb(0x55, 255, 255, 255))
        button.setTextColor(ink)
        button.iconTint = ColorStateList.valueOf(ink)
        button.isSelected = on
    }

    // ---------------------------------------------------------------- El dispositivo

    /** Desde Android 12 hace falta el permiso de dispositivos cercanos. */
    private fun canSeeDevices(): Boolean = canSeeDevices(this)

    private fun askBluetoothPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) bluetoothPermission.launch(Manifest.permission.BLUETOOTH_CONNECT)
    }

    private class Paired(val address: String, val name: String, val detail: String?, val audio: Boolean)

    /** Los dispositivos emparejados con el móvil, los de audio (cascos, manos libres) primero. */
    @SuppressLint("MissingPermission")
    private fun paired(adapter: BluetoothAdapter): List<Paired> = runCatching { adapter.bondedDevices }.getOrNull().orEmpty().map { d ->
        val name = (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) d.alias else null) ?: d.name ?: d.address
        val type = d.bluetoothClass?.majorDeviceClass
        val detail = when (type) {
            BluetoothClass.Device.Major.AUDIO_VIDEO -> "Audio: casco, auriculares, coche…"
            BluetoothClass.Device.Major.WEARABLE -> "Reloj o pulsera"
            BluetoothClass.Device.Major.COMPUTER -> "Ordenador"
            BluetoothClass.Device.Major.PHONE -> "Teléfono"
            else -> null
        }
        Paired(d.address, name, detail, type == BluetoothClass.Device.Major.AUDIO_VIDEO)
    }.sortedWith(compareByDescending<Paired> { it.audio }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name })

    /** La lista para elegir o, si no se puede ver, qué falta y el botón para arreglarlo. */
    private fun showDevices() {
        b.devices.removeAllViews()
        val adapter = getSystemService(BluetoothManager::class.java)?.adapter
        if (adapter == null) {
            problem("Este móvil no tiene Bluetooth.", null) {}
            return
        }
        if (!canSeeDevices()) {
            if (permissionBlocked) {
                problem("Falta el permiso de dispositivos cercanos. Dáselo a NeonNav en los ajustes de Android, en Permisos.", "Abrir los permisos") {
                    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
                }
            } else {
                problem("Para ver tus dispositivos hace falta el permiso de dispositivos cercanos.", "Dar permiso") { askBluetoothPermission() }
            }
            return
        }
        if (!adapter.isEnabled) {
            problem("El Bluetooth está apagado.", "Encenderlo") {
                runCatching { enableBluetooth.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) }
            }
            return
        }
        val list = paired(adapter)
        val chosen = address
        if (list.isEmpty() && chosen == null) {
            problem("No hay ningún dispositivo emparejado con el móvil. Empareja primero el casco o el manos libres.", getString(R.string.vehicle_pair)) { openPairing() }
            return
        }
        problem(null, getString(R.string.vehicle_pair)) { openPairing() }
        // El que tenía, aunque ya no esté emparejado.
        if (chosen != null && list.none { it.address == chosen }) addDevice(Paired(chosen, device.ifBlank { chosen }, "Ya no está emparejado con el móvil", true))
        list.forEach { addDevice(it) }
    }

    private fun problem(text: String?, action: String?, onAction: () -> Unit) {
        b.deviceProblem.isVisible = text != null
        b.deviceProblem.text = text
        b.btnDevices.isVisible = action != null
        b.btnDevices.text = action
        devicesAction = onAction
    }

    private fun addDevice(p: Paired) {
        val row = ItemDeviceBinding.inflate(layoutInflater, b.devices, false)
        // Un dispositivo solo puede decir de un vehículo cuándo vas en él.
        val taken = NavEngine.vehicles.byAddress(p.address)?.takeIf { it.id != original?.id }
        row.title.text = p.name
        row.detail.text = if (taken != null) "Ya es el de «${taken.displayName}»" else p.detail
        row.detail.isVisible = !row.detail.text.isNullOrEmpty()
        row.radio.isChecked = p.address == address
        row.radio.buttonTintList = ColorStateList.valueOf(accent)
        row.radio.isEnabled = taken == null
        if (taken == null) {
            row.root.setOnClickListener {
                address = p.address
                device = p.name
                showDevices()
            }
        } else {
            row.root.alpha = 0.5f
            row.root.isEnabled = false
        }
        // Para el lector de pantalla, la fila es la casilla.
        row.root.contentDescription = listOfNotNull(p.name, row.detail.text?.takeIf { it.isNotEmpty() }, if (row.radio.isChecked) "elegido" else null).joinToString(", ")
        b.devices.addView(row.root)
    }

    private fun openPairing() {
        runCatching { startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }
    }

    // ---------------------------------------------------------------- Guardar

    private fun save() {
        val chosen = address
        if (chosen == null) {
            toast("Elige el dispositivo Bluetooth")
            return
        }
        val name = b.name.text?.toString()?.trim().orEmpty()
        val old = original
        if (old == null) {
            NavEngine.vehicles.add(kind, name, chosen, device)
            toast(if (kind == Vehicle.Kind.MOTO) "Moto añadida" else "Coche añadido")
        } else {
            NavEngine.vehicles.update(old.id) { v ->
                // Con otro dispositivo, si ibas en él se sabrá cuando se conecte el nuevo.
                v.copy(kind = kind, name = name, address = chosen, device = device, ride = v.ride.takeIf { v.address == chosen })
            }
            toast("Guardado")
        }
        val missing = missingPermissions()
        if (missing.isEmpty()) finish() else lastPermissions.launch(missing.toTypedArray())
    }

    private fun missingPermissions(): List<String> = buildList {
        if (!NavEngine.hasLocationPermission()) {
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this@VehicleActivity, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            add(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    // ---------------------------------------------------------------- Dónde está y borrarlo

    private fun showWhere() {
        val v = original?.let { NavEngine.vehicles.get(it.id) } ?: return
        val moto = v.kind == Vehicle.Kind.MOTO
        val searching = v.id in VehicleTracker.locating.value
        val spot = v.parked
        b.where.text = when {
            searching -> "Buscando tu posición…"
            v.ride != null -> if (moto) "Vas en ella ahora" else "Vas en él ahora"
            spot != null -> ParkedVehicle.parkedLine(ParkedVehicle.placeKind(v.kind), spot)
            else -> "Todavía no se sabe"
        }
        b.btnHere.isVisible = v.ride == null
        b.btnHere.isEnabled = !searching
    }

    /** «Está aquí»: por si no se tocó el aviso al bajarse, o para empezar con ella ya aparcada. */
    private fun parkHere() {
        val v = original ?: return
        if (!NavEngine.hasLocationPermission()) {
            locationPermission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            return
        }
        VehicleTracker.parkHere(v.id) { toast("No he podido ver dónde estás. Prueba al aire libre.") }
    }

    private fun confirmDelete() {
        val v = original ?: return
        val it = if (v.kind == Vehicle.Kind.MOTO) "la" else "lo"
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle("¿Borrar «${v.displayName}»?")
            .setMessage("NeonNav dejará de apuntar dónde $it dejas. El dispositivo Bluetooth sigue emparejado con el móvil.")
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.clear) { _, _ ->
                NavEngine.vehicles.delete(v.id)
                VehicleTracker.forget(v.id)
                finish()
            }
            .show()
        dialog.getButton(DialogInterface.BUTTON_POSITIVE)?.setTextColor(Color.parseColor("#FF7A7A"))
        dialog.getButton(DialogInterface.BUTTON_NEGATIVE)?.setTextColor(accent)
    }

    // ---------------------------------------------------------------- Colores

    private fun applyTheme(theme: MapTheme) {
        accent = theme.color("accent")
        val tint = ColorStateList.valueOf(accent)
        for (card in listOf(b.cardDevices, b.cardWhere)) card.background = SettingsStyle.card(this, theme)
        b.btnSave.backgroundTintList = tint
        b.btnSave.setTextColor(SettingsStyle.onAccent(accent))
        val states = arrayOf(intArrayOf(android.R.attr.state_focused), intArrayOf())
        b.nameBox.setBoxStrokeColorStateList(ColorStateList(states, intArrayOf(accent, Color.argb(0x55, 255, 255, 255))))
        b.nameBox.hintTextColor = tint
        for (button in listOf(b.btnDevices, b.btnHere)) button.setTextColor(accent)
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

    companion object {
        private const val EXTRA_ID = "id"

        /** Para añadir uno o, con [id], para cambiar ese. */
        fun intent(context: Context, id: String? = null): Intent = Intent(context, VehicleActivity::class.java).putExtra(EXTRA_ID, id)

        /** Si NeonNav se entera de cuándo se conecta un Bluetooth: desde Android 12, con el permiso de dispositivos cercanos. */
        fun canSeeDevices(context: Context): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
    }
}
