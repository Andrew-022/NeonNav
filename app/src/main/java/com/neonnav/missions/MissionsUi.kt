package com.neonnav.missions

import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.util.TypedValue
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.view.inputmethod.EditorInfo
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.ColorUtils
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputLayout
import com.neonnav.R
import com.neonnav.databinding.ActivityMainBinding
import com.neonnav.databinding.ItemMissionBinding
import com.neonnav.databinding.ItemPlaceBinding
import com.neonnav.geo.Geo
import com.neonnav.map.MapController
import com.neonnav.map.MapIcons
import com.neonnav.map.PlaceIcons
import com.neonnav.model.Destination
import com.neonnav.model.Mission
import com.neonnav.nav.MissionsStore
import com.neonnav.nav.NavEngine
import com.neonnav.nav.PlacesStore
import com.neonnav.net.PhotonGeocoder
import com.neonnav.places.PlaceKind
import com.neonnav.util.Format
import com.neonnav.util.GeoUri
import com.neonnav.util.Images
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Las misiones en la pantalla del móvil: la pestaña y el panel de la izquierda, la ficha de cada
 * misión, el editor (fotos, textos, sitio y color), elegir el sitio moviendo el mapa y el rótulo
 * de "misión completada" al llegar.
 */
class MissionsUi(
    private val activity: AppCompatActivity,
    private val b: ActivityMainBinding,
    private val host: Host,
) {
    interface Host {
        val map: MapController?

        /** Cierra lo demás que pueda estorbar: resultados de búsqueda, ficha de un sitio, teclado. */
        fun closeOthers()

        /** Se abrió o cerró algo de las misiones: recolocar botones y márgenes del mapa. */
        fun panelsChanged()

        /** Ruta hasta el sitio de la misión (la vista previa de siempre, con "Iniciar"). */
        fun go(dest: Destination)

        /** Abre la galería del móvil para elegir una imagen (el resultado llega a [onImagePicked]). */
        fun pickImage()

        /** La ficha de una misión secundaria (un sitio favorito), como la de cualquier sitio del mapa. */
        fun openFavorite(f: PlacesStore.Favorite)
    }

    enum class ImageTarget { PHOTO, COVER }

    /** Lo que se está editando. Vive fuera de la pantalla para no perderlo si esta se recrea (al girar el móvil, por ejemplo). */
    private class Draft(
        val id: String,
        val original: Mission?,
        var friend: String,
        var title: String,
        var description: String,
        var placeName: String,
        var place: Destination?,
        var colorIndex: Int,
    ) {
        var photo: Bitmap? = null
        var removePhoto = false
        var cover: Bitmap? = null
        var removeCover = false
        var picking = false
        var imageTarget = ImageTarget.PHOTO

        /** Se abrió con "Editar" desde la ficha: al cancelar, se vuelve a ella. */
        var fromCard = false

        /** Cómo estaba al abrir el editor. */
        private val start = snapshot()

        private fun snapshot(): List<Any?> =
            listOf(friend.trim(), title.trim(), description.trim(), placeName.trim(), place?.lat, place?.lon, colorIndex)

        /** Hay algo sin guardar (textos, sitio, color o fotos). */
        val changed: Boolean
            get() = snapshot() != start || photo != null || removePhoto || cover != null || removeCover
    }

    private companion object {
        var draft: Draft? = null

        /** El último "has llegado" que ya celebró (para no repetir el rótulo). */
        var celebrated: Int = 0

        const val COVER_HEIGHT_DP = 168
    }

    private val card get() = b.missionCard
    private val drawer get() = b.missionDrawer
    private val editor get() = b.missionEditor
    private val pick get() = b.missionPick
    private val done get() = b.missionDone

    private var accent = Color.parseColor("#FF4FAE")
    private var cardColor = Color.parseColor("#EB111317")
    private var opened: Mission? = null
    private var addressJob: Job? = null
    private var doneJob: Job? = null
    private var binding = false

    /** Ficha de una misión abierta (ocupa la parte de abajo, como la de un sitio). */
    val cardOpen: Boolean get() = card.root.isVisible

    /** Panel lateral abierto. */
    val drawerOpen: Boolean get() = drawer.root.isVisible

    /** Editor o elección del sitio en pantalla: el mapa no debe reaccionar a toques. */
    val fullScreen: Boolean get() = editor.root.isVisible || pick.root.isVisible

    /** Algo de las misiones a la vista (para esconder los botones de tipos de sitio). */
    val busy: Boolean get() = cardOpen || drawerOpen || fullScreen

    fun setup() {
        b.missionTab.setOnClickListener { openDrawer() }
        drawer.btnDrawerClose.setOnClickListener { closeDrawer() }
        drawer.btnNewMission.setOnClickListener { openEditor(null, null) }

        card.btnCoverClose.setOnClickListener { closeCard() }
        card.btnPlainClose.setOnClickListener { closeCard() }
        card.btnGo.setOnClickListener {
            val m = opened ?: return@setOnClickListener
            closeCard()
            host.go(m.destination())
        }
        card.btnEdit.setOnClickListener { opened?.let { openEditor(it, null, fromCard = true) } }

        done.root.setOnClickListener { hideDone() }

        editor.btnEditorClose.setOnClickListener { requestCloseEditor() }
        editor.btnSave.setOnClickListener { save() }
        editor.btnDelete.setOnClickListener { confirmDelete() }
        editor.btnPickPhoto.setOnClickListener { chooseImage(ImageTarget.PHOTO) }
        editor.btnPickCover.setOnClickListener { chooseImage(ImageTarget.COVER) }
        editor.btnRemovePhoto.setOnClickListener {
            draft?.let { d ->
                d.photo = null
                d.removePhoto = true
                bindImages(d)
            }
        }
        editor.btnRemoveCover.setOnClickListener {
            draft?.let { d ->
                d.cover = null
                d.removeCover = true
                bindImages(d)
            }
        }
        editor.btnPickOnMap.setOnClickListener { startPicking() }
        editor.editAddress.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                searchAddress()
                true
            } else {
                false
            }
        }
        editor.editFriend.doAfterTextChanged { text ->
            if (binding) return@doAfterTextChanged
            draft?.let { d ->
                d.friend = text?.toString().orEmpty()
                bindImages(d)
            }
        }
        editor.editTitle.doAfterTextChanged { if (!binding) draft?.title = it?.toString().orEmpty() }
        editor.editDescription.doAfterTextChanged { if (!binding) draft?.description = it?.toString().orEmpty() }
        editor.editPlaceName.doAfterTextChanged { if (!binding) draft?.placeName = it?.toString().orEmpty() }

        pick.btnPickCancel.setOnClickListener { finishPicking(confirm = false) }
        pick.btnPickOk.setOnClickListener { finishPicking(confirm = true) }

        buildColorRow()
        // Si la pantalla se ha recreado con el editor abierto, se vuelve a donde estaba.
        draft?.let { d -> if (d.picking) showPicking(d, moveCamera = false) else showEditor(d) }
        host.panelsChanged()
    }

    // ------------------------------------------------------------------ Estado de la app

    fun onMissionsChanged(list: List<Mission>) {
        if (drawerOpen) refreshDrawer()
        opened?.let { o ->
            val fresh = list.firstOrNull { it.id == o.id }
            if (fresh == null) {
                closeCard()
            } else {
                opened = fresh
                bindCard(fresh)
            }
        }
        updateFlag(NavEngine.state.value)
    }

    fun onStateChanged(st: NavEngine.State) {
        if (st !is NavEngine.State.Idle) {
            closeCard()
            closeDrawer()
        }
        if (st is NavEngine.State.Arrived) {
            val key = System.identityHashCode(st)
            val m = NavEngine.missions.at(st.destination)
            if (m != null && celebrated != key) {
                celebrated = key
                showDone(m)
            }
        } else if (done.root.isVisible && st !is NavEngine.State.Idle) {
            hideDone()
        }
        updateFlag(st)
        // Eligiendo el sitio en el mapa, el panel de la ruta sigue escondido aunque cambie el estado.
        if (pick.root.isVisible) setMapUiVisible(false)
    }

    /** Atrás: cierra lo último que se abrió de las misiones. */
    fun handleBack(): Boolean {
        when {
            done.root.isVisible -> hideDone()
            pick.root.isVisible -> finishPicking(confirm = false)
            editor.root.isVisible -> requestCloseEditor()
            drawerOpen -> closeDrawer()
            cardOpen -> closeCard()
            else -> return false
        }
        return true
    }

    /** La bandera del panel de la ruta: rellena si el destino ya es una misión. */
    private fun updateFlag(st: NavEngine.State) {
        val dest = when (st) {
            is NavEngine.State.Preview -> st.destination
            is NavEngine.State.Arrived -> st.destination
            else -> null
        }
        // Un resultado de Google no puede ser misión: no se puede guardar (ver Destination.googlePlaceId).
        b.btnMission.isVisible = dest != null && dest.saveable
        if (dest != null) {
            val isMission = NavEngine.missions.at(dest) != null
            b.btnMission.setImageResource(if (isMission) R.drawable.ic_flag else R.drawable.ic_flag_border)
            b.btnMission.contentDescription = activity.getString(if (isMission) R.string.mission_edit else R.string.mission_create_here)
        }
    }

    /** La bandera del panel de la ruta: crea una misión en ese destino (o edita la que ya hay). */
    fun onFlagPressed(dest: Destination) {
        val existing = NavEngine.missions.at(dest)
        openEditor(existing, if (existing == null) dest else null)
    }

    // ------------------------------------------------------------------ Panel de misiones

    private fun openDrawer() {
        host.closeOthers()
        closeCard()
        refreshDrawer()
        drawer.root.isVisible = true
        drawer.root.translationX = -dp(320).toFloat()
        drawer.root.animate().translationX(0f).setDuration(220).setInterpolator(DecelerateInterpolator()).start()
        host.panelsChanged()
    }

    fun closeDrawer() {
        if (!drawerOpen) return
        drawer.root.animate().cancel()
        drawer.root.isVisible = false
        drawer.root.translationX = 0f
        host.panelsChanged()
    }

    private fun refreshDrawer() {
        val here = NavEngine.currentLatLon()
        val list = NavEngine.missions.all().let { all ->
            if (here == null) all else all.sortedBy { Geo.distance(here, it.place.latLon) }
        }
        val container = drawer.missionList
        container.removeAllViews()
        drawer.drawerEmpty.isVisible = list.isEmpty()
        list.forEach { m ->
            val row = ItemMissionBinding.inflate(activity.layoutInflater, container, false)
            row.photo.setImageBitmap(blip(m, 50))
            row.title.text = m.displayTitle
            row.subtitle.text = listOfNotNull(
                m.friend.takeIf { it.isNotBlank() },
                here?.let { Format.distance(Geo.distance(it, m.place.latLon)) },
            ).joinToString(" · ")
            row.root.setOnClickListener {
                closeDrawer()
                open(m)
            }
            container.addView(row.root)
        }

        // Misiones secundarias: los sitios favoritos (la estrella de su ficha), los más cercanos primero.
        val side = NavEngine.places.favoritePlaces().let { all ->
            if (here == null) all else all.sortedBy { f -> f.destination?.let { Geo.distance(here, it.latLon) } ?: Double.MAX_VALUE }
        }
        val sideList = drawer.sideList
        sideList.removeAllViews()
        drawer.sideEmpty.isVisible = side.isEmpty()
        side.forEach { f ->
            val d = f.destination ?: return@forEach
            val row = ItemMissionBinding.inflate(activity.layoutInflater, sideList, false)
            bindSideIcon(row.photo, f)
            row.title.text = d.name
            row.subtitle.text = listOfNotNull(
                here?.let { Format.distance(Geo.distance(it, d.latLon)) },
                d.address.takeIf { it.isNotBlank() },
            ).joinToString(" · ")
            row.subtitle.isVisible = row.subtitle.text.isNotEmpty()
            row.root.setOnClickListener {
                closeDrawer()
                host.openFavorite(f)
            }
            sideList.addView(row.root)
        }
    }

    /** El icono de una misión secundaria: el de su tipo de sitio, como en el mapa, o una estrella. */
    private fun bindSideIcon(view: ImageView, f: PlacesStore.Favorite) {
        val kind = f.kind?.let { k -> runCatching { PlaceKind.valueOf(k) }.getOrNull() }?.takeIf { it != PlaceKind.OTHER }
        if (kind != null) {
            view.imageTintList = null
            view.setPadding(dp(6), dp(6), dp(6), dp(6))
            view.setImageBitmap(PlaceIcons.bitmap(activity, NavEngine.currentTheme(), kind))
        } else {
            view.setPadding(dp(11), dp(11), dp(11), dp(11))
            view.setImageResource(R.drawable.ic_star)
            view.imageTintList = ColorStateList.valueOf(accent)
        }
    }

    // ------------------------------------------------------------------ Ficha de una misión

    /** Abre la ficha de una misión y lleva el mapa hasta su sitio. */
    fun open(m: Mission) {
        if (NavEngine.state.value !is NavEngine.State.Idle) return
        host.closeOthers()
        closeDrawer()
        opened = m
        bindCard(m)
        card.root.isVisible = true
        host.panelsChanged()
        // Cuando la ficha ya tiene su altura: el mapa deja el icono a la vista, encima de ella.
        card.root.post {
            if (opened?.id != m.id) return@post
            host.panelsChanged()
            host.map?.focusPoint(m.place.lat, m.place.lon)
        }
    }

    private fun bindCard(m: Mission) {
        val cover = NavEngine.missions.cover(m)
        card.coverFrame.isVisible = cover != null
        card.plainHeader.isVisible = cover == null
        if (cover != null) {
            val dm = activity.resources.displayMetrics
            val aspect = (dm.widthPixels - dp(24)).toFloat() / dp(COVER_HEIGHT_DP)
            // Una franja de la portada: en las imágenes verticales, a la altura de la cara.
            card.cover.setImageBitmap(Images.cropToAspect(cover, aspect, bias = 0.3f))
        }
        card.coverTitle.text = m.displayTitle
        card.plainTitle.text = m.displayTitle
        card.photo.setImageBitmap(blip(m, 46))
        card.friend.text = m.friend.ifBlank { m.place.name }
        val here = NavEngine.currentLatLon()
        card.where.text = listOfNotNull(
            m.place.name.takeIf { it.isNotBlank() && !it.equals(m.friend, ignoreCase = true) },
            m.place.address.takeIf { it.isNotBlank() },
            here?.let { "a " + Format.distance(Geo.distance(it, m.place.latLon)) },
        ).joinToString(" · ")
        card.description.text = m.description
        card.description.isVisible = m.description.isNotBlank()
    }

    fun closeCard() {
        if (!cardOpen && opened == null) return
        opened = null
        card.root.isVisible = false
        host.panelsChanged()
    }

    // ------------------------------------------------------------------ "Misión completada"

    private fun showDone(m: Mission) {
        done.donePhoto.setImageBitmap(blip(m, 132))
        done.doneMission.text = m.displayTitle
        done.doneLine.text = listOf(m.friend, "+1 de amistad").filter { it.isNotBlank() }.joinToString(" · ")
        done.root.animate().cancel()
        done.root.alpha = 0f
        done.root.isVisible = true
        done.root.animate().alpha(1f).setDuration(250).start()
        done.doneTitle.scaleX = 1.7f
        done.doneTitle.scaleY = 1.7f
        done.doneTitle.animate().scaleX(1f).scaleY(1f).setDuration(500).setInterpolator(OvershootInterpolator(1.6f)).start()
        doneJob?.cancel()
        doneJob = activity.lifecycleScope.launch {
            delay(7_000)
            hideDone()
        }
    }

    private fun hideDone() {
        doneJob?.cancel()
        if (!done.root.isVisible) return
        done.root.animate().alpha(0f).setDuration(250).withEndAction {
            done.root.isVisible = false
            done.root.alpha = 1f
        }.start()
    }

    // ------------------------------------------------------------------ Editor

    /** Editor de [m] o, si es null, de una misión nueva (en [place], si viene). */
    fun openEditor(m: Mission?, place: Destination?, fromCard: Boolean = false) {
        host.closeOthers()
        closeCard()
        closeDrawer()
        val d = Draft(
            id = m?.id ?: MissionsStore.newId(),
            original = m,
            friend = m?.friend.orEmpty(),
            title = m?.title.orEmpty(),
            description = m?.description.orEmpty(),
            placeName = m?.place?.name ?: place?.name.orEmpty(),
            place = m?.place ?: place,
            colorIndex = m?.colorIndex ?: (NavEngine.missions.all().size % Mission.COLORS.size),
        )
        d.fromCard = fromCard
        draft = d
        showEditor(d)
        editor.editorScroll.scrollTo(0, 0)
    }

    private fun showEditor(d: Draft) {
        binding = true
        editor.editorTitle.setText(if (d.original == null) R.string.mission_new else R.string.mission_edit)
        editor.editFriend.setText(d.friend)
        editor.editTitle.setText(d.title)
        editor.editDescription.setText(d.description)
        editor.editPlaceName.setText(d.placeName)
        editor.editAddress.setText("")
        editor.editFriend.error = null
        binding = false
        editor.addressResults.removeAllViews()
        editor.addressProgress.isVisible = false
        bindImages(d)
        bindPlace(d)
        bindColors(d)
        editor.btnDelete.isVisible = d.original != null
        pick.root.isVisible = false
        editor.root.isVisible = true
        setMapUiVisible(true)
        host.panelsChanged()
    }

    fun closeEditor() {
        addressJob?.cancel()
        draft = null
        hideKeyboard()
        editor.root.isVisible = false
        pick.root.isVisible = false
        setMapUiVisible(true)
        host.panelsChanged()
    }

    private fun currentPhoto(d: Draft): Bitmap? =
        d.photo ?: if (d.removePhoto) null else d.original?.let { NavEngine.missions.photo(it) }

    private fun currentCover(d: Draft): Bitmap? =
        d.cover ?: if (d.removeCover) null else d.original?.let { NavEngine.missions.cover(it) }

    private fun bindImages(d: Draft) {
        val preview = Mission(d.id, d.friend, d.title, d.place ?: Destination("", "", 0.0, 0.0), d.colorIndex)
        val photo = currentPhoto(d)
        editor.editPhoto.setImageBitmap(MapIcons.missionBlip(activity, preview, photo, 92))
        val cover = currentCover(d)
        if (cover != null) {
            editor.editCover.setImageBitmap(cover)
            editor.editCover.scaleType = ImageView.ScaleType.CENTER_CROP
            editor.editCover.imageTintList = null
            editor.editCover.setPadding(0, 0, 0, 0)
        } else {
            editor.editCover.setImageResource(R.drawable.ic_photo)
            editor.editCover.scaleType = ImageView.ScaleType.FIT_CENTER
            editor.editCover.imageTintList = ColorStateList.valueOf(Color.argb(0x66, 255, 255, 255))
            val pad = dp(28)
            editor.editCover.setPadding(pad, pad, pad, pad)
        }
        editor.btnRemovePhoto.isEnabled = photo != null
        editor.btnRemoveCover.isEnabled = cover != null
        // (Que se note cuando no hay nada que quitar.)
        editor.btnRemovePhoto.alpha = if (photo != null) 1f else 0.35f
        editor.btnRemoveCover.alpha = if (cover != null) 1f else 0.35f
    }

    private fun bindPlace(d: Draft) {
        val p = d.place
        if (p == null) {
            editor.editPlace.text = "Sin elegir: busca la dirección o elígela en el mapa"
            editor.editPlace.setTextColor(Color.parseColor("#FF7A7A"))
        } else {
            editor.editPlace.text = p.address.ifBlank { GeoUri.coordsText(p.lat, p.lon) }
            editor.editPlace.setTextColor(Color.WHITE)
        }
    }

    private fun buildColorRow() {
        val row = editor.colorRow
        row.removeAllViews()
        Mission.COLORS.indices.forEach { i ->
            val v = View(activity)
            val size = dp(34)
            v.layoutParams = LinearLayout.LayoutParams(size, size).apply { marginEnd = dp(10) }
            v.contentDescription = "Color ${i + 1}"
            v.setOnClickListener {
                draft?.let { d ->
                    d.colorIndex = i
                    bindColors(d)
                    bindImages(d)
                }
            }
            row.addView(v)
        }
    }

    private fun bindColors(d: Draft) {
        val row = editor.colorRow
        for (i in 0 until row.childCount) {
            row.getChildAt(i).background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Mission.colorOf(i))
                if (i == Math.floorMod(d.colorIndex, Mission.COLORS.size)) {
                    setStroke(dp(3), Color.WHITE)
                } else {
                    setStroke(max(1, dp(1)), Color.argb(0x66, 0, 0, 0))
                }
            }
        }
    }

    private fun chooseImage(target: ImageTarget) {
        val d = draft ?: return
        d.imageTarget = target
        host.pickImage()
    }

    /** La imagen elegida en la galería: la foto del icono (recortada en cuadrado) o la portada (entera). */
    fun onImagePicked(uri: Uri) {
        val target = draft?.imageTarget ?: return
        activity.lifecycleScope.launch {
            val bmp = withContext(Dispatchers.IO) {
                runCatching {
                    if (target == ImageTarget.PHOTO) Images.loadSquare(activity, uri) else Images.loadFit(activity, uri, 1200)
                }.getOrNull()
            }
            val d = draft ?: return@launch
            if (bmp == null) {
                toast("No se pudo abrir la imagen")
                return@launch
            }
            if (target == ImageTarget.PHOTO) {
                d.photo = bmp
                d.removePhoto = false
            } else {
                d.cover = bmp
                d.removeCover = false
            }
            bindImages(d)
        }
    }

    private fun searchAddress() {
        val q = editor.editAddress.text?.toString()?.trim().orEmpty()
        if (q.length < 2) return
        hideKeyboard()
        addressJob?.cancel()
        addressJob = activity.lifecycleScope.launch {
            editor.addressProgress.isVisible = true
            try {
                val near = NavEngine.currentLatLon() ?: draft?.place?.latLon
                showAddressResults(PhotonGeocoder.search(q, near, limit = 5))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showAddressMessage("No se pudo buscar. ¿Hay conexión a internet?")
            } finally {
                editor.addressProgress.isVisible = false
            }
        }
    }

    private fun showAddressResults(list: List<Destination>) {
        val container = editor.addressResults
        container.removeAllViews()
        if (list.isEmpty()) {
            showAddressMessage("Sin resultados")
            return
        }
        list.forEach { dest ->
            val row = ItemPlaceBinding.inflate(activity.layoutInflater, container, false)
            row.title.text = dest.name
            row.subtitle.text = dest.address
            row.subtitle.isVisible = dest.address.isNotBlank()
            row.icon.setImageResource(R.drawable.ic_place)
            row.icon.imageTintList = ColorStateList.valueOf(accent)
            row.root.setOnClickListener { usePlace(dest) }
            container.addView(row.root)
        }
    }

    private fun showAddressMessage(text: String) {
        val container = editor.addressResults
        container.removeAllViews()
        container.addView(TextView(activity).apply {
            this.text = text
            setTextColor(Color.parseColor("#CCFFFFFF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setPadding(0, dp(10), 0, dp(10))
        })
    }

    private fun usePlace(dest: Destination) {
        val d = draft ?: return
        d.place = Destination(dest.name, listOf(dest.name, dest.address).filter { it.isNotBlank() }.distinct().joinToString(", "), dest.lat, dest.lon)
        if (d.placeName.isBlank()) {
            d.placeName = dest.name
            binding = true
            editor.editPlaceName.setText(dest.name)
            binding = false
        }
        binding = true
        editor.editAddress.setText("")
        binding = false
        editor.addressResults.removeAllViews()
        bindPlace(d)
    }

    private fun save() {
        val d = draft ?: return
        val friend = d.friend.trim()
        val place = d.place
        if (friend.isEmpty()) {
            editor.editFriend.error = "Pon el nombre de tu amigo"
            editor.editFriend.requestFocus()
            return
        }
        if (place == null) {
            toast("Falta la ubicación: búscala o elígela en el mapa")
            return
        }
        val mission = Mission(
            id = d.id,
            friend = friend,
            title = d.title.trim(),
            place = place.copy(name = d.placeName.trim().ifBlank { place.name.ifBlank { "Casa de $friend" } }),
            colorIndex = Math.floorMod(d.colorIndex, Mission.COLORS.size),
            photoStamp = d.original?.photoStamp ?: 0L,
            description = d.description.trim(),
            coverStamp = d.original?.coverStamp ?: 0L,
        )
        val saved = NavEngine.missions.save(
            mission,
            newPhoto = d.photo,
            removePhoto = d.removePhoto && d.photo == null,
            newCover = d.cover,
            removeCover = d.removeCover && d.cover == null,
        )
        closeEditor()
        toast(if (d.original == null) "Misión creada" else "Misión guardada")
        if (NavEngine.state.value is NavEngine.State.Idle) open(saved)
    }

    private fun confirmDelete() {
        val original = draft?.original ?: return
        val dialog = MaterialAlertDialogBuilder(activity)
            .setTitle("¿Borrar la misión?")
            .setMessage("«${original.displayTitle}» desaparecerá del mapa, con sus fotos. No se puede deshacer.")
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.clear) { _, _ ->
                NavEngine.missions.delete(original.id)
                closeEditor()
                toast("Misión borrada")
            }
            .show()
        styleDestructive(dialog)
    }

    /** Cerrar el editor: si hay algo sin guardar, primero pregunta. */
    private fun requestCloseEditor() {
        val d = draft
        if (d == null || !d.changed) {
            cancelEditor()
            return
        }
        hideKeyboard()
        val original = d.original
        val dialog = MaterialAlertDialogBuilder(activity)
            .setTitle("¿Descartar los cambios?")
            .setMessage(
                if (original == null) "La misión nueva no se guardará."
                else "Lo que has cambiado en «${original.displayTitle}» no se guardará."
            )
            .setNegativeButton("Seguir editando", null)
            .setPositiveButton("Descartar") { _, _ -> cancelEditor() }
            .show()
        styleDestructive(dialog)
    }

    /** Cierra sin guardar; si se vino de la ficha de la misión, la vuelve a abrir. */
    private fun cancelEditor() {
        val back = draft?.takeIf { it.fromCard }?.original
        closeEditor()
        back?.let { NavEngine.missions.get(it.id) }?.let { open(it) }
    }

    /** El botón que tira algo, en rojo (como "Borrar misión"); el otro, con el color del estilo. */
    private fun styleDestructive(dialog: androidx.appcompat.app.AlertDialog) {
        dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE)?.setTextColor(Color.parseColor("#FF7A7A"))
        dialog.getButton(android.content.DialogInterface.BUTTON_NEGATIVE)?.setTextColor(accent)
    }

    // ------------------------------------------------------------------ Elegir el sitio en el mapa

    private fun startPicking() {
        val d = draft ?: return
        hideKeyboard()
        d.picking = true
        showPicking(d, moveCamera = true)
    }

    private fun showPicking(d: Draft, moveCamera: Boolean) {
        editor.root.isVisible = false
        pick.root.isVisible = true
        setMapUiVisible(false)
        // Primero los márgenes del mapa sin paneles, para que el punto quede bajo la chincheta.
        host.panelsChanged()
        if (moveCamera) {
            val target = d.place?.latLon ?: NavEngine.currentLatLon()
            target?.let { host.map?.focusPoint(it.lat, it.lon, minZoom = 17.5, flat = true) }
        }
    }

    private fun finishPicking(confirm: Boolean) {
        val d = draft ?: return
        if (confirm) {
            val point = host.map?.let { pinPoint(it) }
            if (point != null) {
                val old = d.place
                // Si solo se ha afinado el punto (misma calle), la dirección sigue valiendo.
                val keepAddress = old != null && old.address.isNotBlank() && Geo.distance(old.latLon, point) < 150.0
                d.place = Destination(
                    // Sin nombre, al guardar se llamará "Casa de" y el amigo.
                    name = d.placeName.ifBlank { old?.name.orEmpty() },
                    address = if (keepAddress) old!!.address else GeoUri.coordsText(point.lat, point.lon),
                    lat = point.lat,
                    lon = point.lon,
                )
            }
        }
        d.picking = false
        showEditor(d)
    }

    /** Coordenadas de la punta de la chincheta (en el centro de la capa). */
    private fun pinPoint(map: MapController): com.neonnav.model.LatLon {
        val pin = IntArray(2)
        pick.pickPin.getLocationOnScreen(pin)
        val origin = IntArray(2)
        b.mapView.getLocationOnScreen(origin)
        val x = pin[0] + pick.pickPin.width / 2f - origin[0]
        val y = pin[1] + pick.pickPin.height * (22f / 24f) - origin[1]
        return map.latLonAt(x, y)
    }

    /** Mientras se elige el sitio, fuera buscador y botones: solo el mapa y la chincheta. */
    private fun setMapUiVisible(visible: Boolean) {
        b.topArea.isVisible = visible
        b.sideButtons.isVisible = visible
        b.bottomPanel.isVisible = visible && NavEngine.state.value !is NavEngine.State.Idle
    }

    // ------------------------------------------------------------------ Colores del estilo

    fun applyTheme(accent: Int, cardColor: Int) {
        this.accent = accent
        this.cardColor = cardColor
        val accentList = ColorStateList.valueOf(accent)
        val onAccent = if (ColorUtils.calculateLuminance(accent) > 0.25) Color.BLACK else Color.WHITE
        val stroke = Color.argb(0x33, 255, 255, 255)
        // El panel y la ficha, casi opacos: van encima del buscador y de muchos iconos del mapa.
        fun cardBg(alpha: Int = Color.alpha(cardColor)) = GradientDrawable().apply {
            cornerRadius = dp(18).toFloat()
            setColor(ColorUtils.setAlphaComponent(cardColor, alpha))
            setStroke(max(1, dp(1)), stroke)
        }

        b.missionTab.background = GradientDrawable().apply {
            val r = dp(16).toFloat()
            cornerRadii = floatArrayOf(0f, 0f, r, r, r, r, 0f, 0f)
            setColor(cardColor)
            setStroke(max(1, dp(1)), stroke)
        }
        b.missionTab.imageTintList = accentList
        b.btnMission.imageTintList = accentList

        drawer.root.background = cardBg(0xFA)
        drawer.drawerFlag.imageTintList = accentList
        drawer.sideStar.imageTintList = accentList
        drawer.btnNewMission.backgroundTintList = accentList
        drawer.btnNewMission.setTextColor(onAccent)
        drawer.btnNewMission.iconTint = ColorStateList.valueOf(onAccent)

        card.root.background = cardBg(0xF5)
        card.root.clipToOutline = true
        card.coverShade.background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Color.TRANSPARENT, Color.argb(0x40, 0, 0, 0), ColorUtils.setAlphaComponent(cardColor, 0xF2)),
        )
        card.btnCoverClose.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.argb(0x8C, 0, 0, 0))
        }
        card.coverKicker.setTextColor(accent)
        card.plainKicker.setTextColor(accent)
        card.btnGo.backgroundTintList = accentList
        card.btnGo.setTextColor(onAccent)

        done.doneTitle.setShadowLayer(8f, 0f, 3f, Color.BLACK)

        editor.root.background = ColorDrawable(ColorUtils.setAlphaComponent(cardColor, 0xFF))
        editor.btnSave.backgroundTintList = accentList
        editor.btnSave.setTextColor(onAccent)
        editor.addressProgress.indeterminateTintList = accentList
        listOf(editor.editFriend, editor.editTitle, editor.editDescription, editor.editPlaceName, editor.editAddress).forEach { e ->
            generateSequence(e.parent) { it.parent }.filterIsInstance<TextInputLayout>().firstOrNull()?.let { til ->
                til.boxStrokeColor = accent
                til.hintTextColor = accentList
            }
        }

        pick.pickPin.imageTintList = accentList
        pick.pickHint.background = cardBg()
        pick.pickBar.background = cardBg()
        pick.btnPickOk.backgroundTintList = accentList
        pick.btnPickOk.setTextColor(onAccent)
        draft?.let { bindColors(it) }
    }

    // ------------------------------------------------------------------ Utilidades

    private fun blip(m: Mission, sizeDp: Int): Bitmap = MapIcons.missionBlip(activity, m, NavEngine.missions.photo(m), sizeDp)

    private fun hideKeyboard() {
        WindowCompat.getInsetsController(activity.window, b.root).hide(WindowInsetsCompat.Type.ime())
    }

    private fun toast(text: String) = Toast.makeText(activity, text, Toast.LENGTH_SHORT).show()

    private fun dp(value: Int): Int = (value * activity.resources.displayMetrics.density).roundToInt()
}
