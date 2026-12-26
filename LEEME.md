# NeonNav: navegador GPS con estilo GTA para el móvil y Android Auto

NeonNav es un navegador paso a paso (busca un sitio, calcula la ruta y te guía por voz en español)
cuyo mapa imita el de GTA VI: suelo gris claro, edificios azul lavanda en relieve, autopistas
amarillo pálido, mar cian, montañas sombreadas y la flecha del jugador. La ruta es rosa, como al
marcar una misión, y se difumina justo antes de la flecha. Si el destino queda fuera de la
pantalla, un punto rosa en el borde del mapa indica hacia dónde está (en el móvil puedes tocarlo
para ver lo que queda de ruta). Igual, una **N** en el borde marca hacia dónde queda el norte (se
puede quitar en **Ajustes**) y gira alrededor del mapa al girar tú. En el móvil, el punto y la N no
se meten detrás de los botones ni de la pestaña de misiones: se corren por el borde hasta donde no
tapan. Funciona en el móvil y en la pantalla del coche con Android Auto; en el coche, con el estilo
GTA V, debajo del mapa salen las barras de vida, blindaje y estamina, como en el radar del juego.

Como en Google Maps, puedes buscar sitios por tipo (comida, gasolineras, farmacias…) o por nombre
(«sakura», «spar»…) en lo que ves en pantalla: salen todos los de esa zona en el mapa y, abajo, en
una lista del más cercano al más lejano. También encuentra pueblos, municipios, islas y provincias,
y los resalta en el mapa con su contorno. Al acercar el mapa salen restaurantes, tiendas, playas y demás con su icono, y al tocarlos ves su ficha: horario,
dirección, teléfono, web y un botón para ver sus reseñas. Con una clave de Google (opcional, ver
«Fichas de Google»), la ficha trae además las fotos, la valoración y las reseñas de Google, y en el
móvil los resultados de las búsquedas son los de Google. La estrella de cada sitio lo guarda en
favoritos, que salen como **misiones secundarias** en el panel de misiones.

Está afinado y probado para **Gran Canaria**:
- Relieve de la isla: barrancos y cumbre.
- Pinares (Tamadaba, Inagua, Pajonales).
- Dunas y playas en dorado.
- Picos con su altura (Roque Nublo, Morro de la Agujereada…).
- Ruta de prueba: Las Palmas → Faro de Maspalomas por la GC-1.
- Sus 17 radares fijos y de tramo, en el mapa y con aviso al acercarte. También están los del
  resto de España (ver «Radares» en la sección 3).

Incluye cuatro estilos y un modo automático, que cambias con el botón de capas (en este orden):

| Estilo           | Aspecto                                                          |
|------------------|------------------------------------------------------------------|
| **GTA VI**       | Mapa de día de GTA VI, con colores medidos del juego (por defecto) |
| **GTA VI Noche** | Mapa de noche de GTA VI: azul marino, edificios lavanda, mar morado |
| **GTA VI automático** | GTA VI de día y GTA VI Noche de noche: cambia solo al salir y al ponerse el sol |
| **GTA V**        | Radar de GTA V: manzanas casi negras, calles gris claro y ruta morada (colores medidos del juego). En el coche, debajo, las barras verde, azul y amarilla |
| **Vice '86**     | Neón ochentero: violeta, rosa y cian                             |

**GTA VI automático**:
- Al elegirlo, el aviso dice cuándo cambia, por ejemplo «pasa a noche a las 18:07».
- Mira el sol donde estás (sin ubicación, el de Gran Canaria) cada 30 segundos. La salida y la
  puesta del sol las calcula el móvil, sin internet.
- Vale igual en el coche: el mapa cambia a la vez en las dos pantallas.

> El estilo está *inspirado* en el juego. Los colores e iconos son originales y no usa logotipos,
> fuentes ni gráficos de Rockstar.

---

## 1. Instalar en el móvil

**Para usarla en el coche, instálala desde Google Play** (pruebas internas, sección 9): en un coche
de verdad, Android Auto solo la enseña si viene de ahí. Si ya la tienes de Google Play, no le
instales encima el APK: lleva otra firma y Android no lo deja.

Para instalarla a mano, el instalable es **`NeonNav.apk`**, en la carpeta del proyecto. Si lo
compilas tú, sale como `app\build\outputs\apk\release\app-release.apk` (sección 6).

**Opción A: sin cables**
1. Pasa `NeonNav.apk` al móvil (por Google Drive, por correo o con el cable USB como archivo).
2. Ábrelo desde el móvil. Si Android pregunta, permite *Instalar apps desconocidas* para esa app
   (Drive, Archivos…).
3. Abre **NeonNav** y acepta los permisos de **ubicación** y de **notificaciones**.

**Opción B: con cable (depuración USB)**
1. En el móvil, ve a *Ajustes → Información del teléfono* y toca 7 veces *Número de compilación*.
2. Ve a *Ajustes → Sistema → Opciones para desarrolladores* y activa *Depuración USB*.
3. En el PC, ejecuta:
   ```powershell
   & "$env:ANDROID_HOME\platform-tools\adb.exe" install -r NeonNav.apk
   ```

## 2. Activarlo en Android Auto

Si la instalaste desde Google Play (sección 9), sale en el menú de apps del coche y no hace falta
nada más. Lo que sigue es para la que se instala a mano.

Android Auto solo deja funcionar NeonNav en el coche si activas sus *Fuentes desconocidas*:

1. En el móvil, abre los ajustes de **Android Auto**: *Ajustes → Dispositivos conectados →
   Preferencias de conexión → Android Auto*, o busca "Android Auto" en los ajustes.
2. Baja hasta **Versión** y tócala **10 veces**. Acepta el aviso: se activa el modo desarrollador.
3. Menú **⋮** (arriba a la derecha) → **Ajustes para desarrolladores** → activa
   **Fuentes desconocidas** (*Unknown sources*).
4. Conecta el móvil al coche.

**En el coche, NeonNav no sale en el menú de apps.** Android Auto solo pone en ese menú las apps
de navegación como NeonNav si se instalaron desde Google Play, y *Fuentes desconocidas* no cambia
eso (para eso está la sección 9). En la pantalla de coche del PC (sección 8) sí sale, porque ahí
Android Auto no lo comprueba.

Lo que sí hace Android Auto es abrir sola, al conectar, la última app de navegación que usaste:

- Mientras NeonNav sea esa app, se abre sola al arrancar el coche. Si cambias a Spotify u otra
  app, vuelves a NeonNav con su icono de la barra lateral.
- **No abras Google Maps ni Waze en el coche.** Pasarían a ser tu app de navegación, y NeonNav ya
  no se podría abrir en ese viaje ni en los siguientes.
- **Si pasa, para recuperarla:** en casa, abre la pantalla de coche del PC (sección 8), toca
  NeonNav en el menú de apps y cierra la ventana. En el siguiente viaje se abre sola otra vez.

## 3. Cómo se usa

**En el móvil**
- Escribe en **"¿A dónde vamos?"** o **mantén pulsado el mapa** para ir a ese punto.
- Pulsa **Iniciar** para empezar el guiado y **Salir** para terminarlo.
- La **estrella** (en la ficha de un sitio o en el panel de la ruta) lo guarda en favoritos, que
  salen en el mapa con una estrella y en el panel **Misiones** como **misiones secundarias** (ver
  «Misiones secundarias»).
  Favoritos y recientes salen también al tocar el buscador.
- Botones laterales: **engranaje** (abre **Ajustes**), **capas** (cambia el estilo), **altavoz**
  (elige qué se oye) y **diana** (vuelve a centrar el mapa en ti).
- El **altavoz** funciona como el de Google Maps. En el móvil abre un menú con tres opciones; en el
  coche, cada toque pasa a la siguiente y dice cuál queda, para no tener que mirar. El dibujo del
  botón es el de la opción puesta, que se guarda para la próxima vez:

  | Opción                     | Qué se oye                                                     |
  |----------------------------|----------------------------------------------------------------|
  | **Indicaciones completas** | Los giros y los radares                                        |
  | **Solo radares**           | Los avisos de radar, con su sonido y su voz; de la ruta, nada  |
  | **En silencio**            | Nada                                                           |

  Todo esto suena solo con una ruta puesta; sin ruta, NeonNav va callado. Lo que se ve no cambia: las
  indicaciones y la tarjeta del radar salen con las tres. Al elegir
  *Solo radares* en el móvil suena el aviso una vez, para que lo reconozcas y ajustes el volumen (es
  el de la música).
- Las indicaciones hablan de tú y sin rodeos: **«En la rotonda, toma la segunda salida»**. En las
  bifurcaciones de una autopista dicen el carril (**«Mantente en el carril izquierdo para seguir por la
  GC-3»**) o **«En la bifurcación, sigue recto»**. En las demás carreteras dicen solo el lado
  («Mantente a la izquierda»): si son de doble sentido, el carril izquierdo es el contrario.
- Puedes abrir en NeonNav ubicaciones compartidas desde otras apps (enlaces `geo:`).

**Ajustes** (el engranaje de los botones laterales)
- Todo viene activado, salvo la nieve y la escarcha, que salen solas en Navidad. Cada cambio vale
  al momento, también en la pantalla del coche, y se guarda para la próxima vez.
- **N de norte**: la N del borde del mapa, en el móvil y en el coche.
- **Nieve de Navidad** y **Escarcha en los bordes**, cada una por su lado: copos que caen sobre el
  mapa, y escarcha con cristales de hielo en los bordes, en el móvil y en el coche, también
  mientras conduces. Los copos van con el mapa: al arrastrarlo, girarlo o acercarlo, o al avanzar
  conduciendo, se mueven con él, los lejanos como el suelo y los cercanos algo más, y los que se
  salen vuelven a entrar por donde aparece mapa nuevo; la escarcha se queda quieta en la pantalla,
  como en un cristal helado. Van encima del mapa y debajo de los botones, la N y el punto del
  destino, y no se pueden tocar (los toques pasan al mapa). Las dos salen
  solas del 1 de diciembre al 6 de enero; lo que elijas aquí vale hasta que empiece o acabe la
  Navidad (quitadas en Navidad, vuelven la siguiente). Todo lo dibuja NeonNav, sin imágenes. Para
  gastar poca batería, la escarcha se pinta una vez y no se repinta, y los copos se mueven a 30
  fotogramas por segundo (20 en el coche o con el ahorro de batería) y solo mientras se ven; con
  las animaciones del sistema quitadas no nieva. Ojo si algún día se publica para todo el mundo en
  Android Auto: las normas de Google para apps de coche (SA-1) no dejan poner animaciones en la
  pantalla del coche mientras se conduce, así que en el coche habría que volver a parar la nieve al
  conducir (en pruebas internas no hay esa revisión).
- **Barras de vida, blindaje y estamina**: con el estilo GTA V, debajo del mapa del coche, una
  franja oscura con la barra verde (la mitad del ancho), la azul y la amarilla, como en el radar del
  juego. Son de adorno (siempre llenas) y las dibuja NeonNav: no son imágenes del juego. Van por
  todo el borde de abajo del mapa, por debajo de las tarjetas y los botones de Android Auto, también
  con la pantalla dividida (hasta la tarjeta de la música), y la N y el punto del destino quedan
  encima. Con los otros estilos no salen.
- **Guardar dónde aparcas el coche**: si lo desactivas, al desconectar Android Auto no se apunta
  nada y se olvida el sitio que hubiera guardado (ver «Tu casa y tu coche aparcado»).
- **Añadir vehículo**: una moto u otro coche, que se apuntan solos por su Bluetooth (ver «Tu moto u
  otro coche»). Los que ya tienes salen encima: toca uno para cambiarlo, decir que está donde estás
  tú o borrarlo.

**Sitios (comida, gasolineras, farmacias…)**
- Bajo el buscador hay botones por tipo: **Comida**, **Cafeterías**, **Gasolineras**,
  **Supermercados**, **Farmacias**, **Aparcamiento**, **Bares**, **Playas**, **Qué ver**,
  **Cajeros** y **Hoteles**. Buscan en lo que se ve en pantalla y los marcan en el mapa.
- También puedes escribirlo: con «farmacia» o «dónde comer», arriba de los resultados sale
  «Farmacias en esta zona». Si pulsas buscar en el teclado, busca directamente.
- **Por nombre**: escribe «sakura», «spar»… y pulsa buscar en el teclado, o toca la fila
  **Buscar «sakura» en esta zona** de las sugerencias. Salen todos los que hay en pantalla, en el
  mapa y en la lista de abajo. Si en pantalla no hay ninguno, salen los más cercanos (hasta 25 km) y
  el mapa va a ellos. Si tampoco, quedan las sugerencias de siempre (sitios más lejanos, calles…).
- **Qué zona se busca**: lo que se ve en pantalla debajo del buscador, como en Google Maps. Si el
  mapa te sigue, es lo que tienes alrededor; si lo has movido (estás en Vecindario y miras Las
  Palmas), busca en Las Palmas.
  - La lista dice **«20 sitios en esta zona»** o, si ahí no había ninguno, **«Ninguno a la vista ·
    los 3 más cercanos»**.
  - El mapa no se mueve si se ven todos. Si la lista tapa alguno, se desplaza o se aleja lo justo
    para que se vean; nunca se acerca.
  - Con resultados puestos, mueve el mapa con el dedo y sale el botón **Buscar en esta zona**,
    debajo de los de tipo: repite la búsqueda en lo que se ve ahora.
- **La lista de abajo** trae todos los resultados, del más cercano al más lejano, con la distancia,
  si está abierto y la dirección. Ocupa como mucho media pantalla: desliza dentro de ella para ver
  el resto. Arrástrala hacia abajo, o toca su título, para recogerla y ver el mapa entero, y súbela
  igual. Toca un sitio para abrir su ficha; al cerrarla vuelves a la lista. La **X** o **Atrás**
  quitan la búsqueda.
- **Con la clave de Google** (ver «Fichas de Google»), al pulsar buscar o un botón de tipo, la lista
  de abajo es la de Google: hasta 20 sitios, del más cercano al más lejano, con su valoración, tipo,
  si está abierto y dirección. En el mapa cada uno es un punto sin nombre (las normas de Google no
  dejan poner sus nombres sobre otro mapa). Toca uno, en la lista o en el mapa, para ver su ficha de
  Google y **Cómo llegar**; si solo hay uno, su ficha sale directamente. Su **estrella** también lo
  guarda en favoritos, con el nombre que le pongas (ver «Misiones secundarias»). Las playas siguen saliendo
  de OpenStreetMap, y también todo lo demás si vas a más de unos 15 km/h, si Google falla o si no
  encuentra nada. Las sugerencias mientras escribes siguen siendo las de Photon.
- Al acercar el mapa salen los sitios con su icono. Toca uno para abrir su ficha:
  - si está **abierto o cerrado** y su horario;
  - dirección;
  - **Cómo llegar**, **Llamar** y **Web** (estos dos, si los tiene);
  - la **estrella**, arriba junto a la X, que lo guarda en favoritos (misiones secundarias);
  - **Reseñas**, que abre el sitio en Google Maps para ver opiniones y fotos.
- Con la clave de Google (ver «Fichas de Google»), la ficha enseña además la de Google:
  valoración, tipo, precio, si está abierto y dirección. Las fotos están en **Reseñas**, que abre
  dentro de la app la ficha completa de Google, con fotos, reseñas, horario, teléfono y web. Se
  cierra deslizándola hacia abajo, tocando fuera o con Atrás.
- Mientras conduces solo quedan en el mapa gasolineras, hospitales, comisarías y el aeropuerto.
- Tipos de sitio con icono propio: restaurantes, comida rápida, cafeterías, bares, panaderías,
  heladerías, supermercados, tiendas, ropa, **zapaterías**, **electrónica y música**,
  **tatuajes**, **perfumerías**, **vinos y licores**, farmacias, hospitales, salud, gasolineras,
  aparcamientos, bancos, alojamiento, playas, lugares de interés, policía, peluquerías,
  gimnasios, **billares**, **puertos**, **golf**, **tenis** y **aeropuertos**.
  - Billares y casi todas las pistas de tenis no tienen nombre en el mapa, así que esos dos
    iconos salen sobre todo en las búsquedas y en las fichas.
  - El aeropuerto se ve desde lejos (como las gasolineras) y abre su ficha como cualquier sitio.
- Cada estilo tiene sus iconos:

  | Estilo                | Iconos                                                                |
  |-----------------------|-----------------------------------------------------------------------|
  | GTA VI / GTA VI Noche | Casillas de color liso con borde fino gris y el dibujo grande; borde rojo en hospitales, golf, tenis y aeropuertos |
  | GTA V                 | Dibujo blanco con contorno negro                                      |
  | Vice '86              | Círculo oscuro con aro blanco, como sus gasolineras                   |

  Las casillas de GTA VI imitan el *estilo* de los iconos del juego (proporciones, grosor del
  borde, colores de fondo), pero todos los dibujos son propios.

**Pueblos, municipios, islas y provincias**
- Escribe «Telde», «Vecindario», «Gran Canaria»… y pulsa buscar en el teclado, o toca su fila en
  las sugerencias: la del icono de zona, con el tipo debajo («Municipio · Las Palmas, Canarias»).
- El mapa va allí y resalta la zona con su contorno (línea discontinua y un relleno suave) y una
  chincheta. Abajo sale su ficha con **Cómo llegar**. La **X** quita la zona y deja el mapa donde
  está, por si quieres buscar dentro (por ejemplo, **Cafeterías**).
- «Las Palmas» es la ciudad. Para la provincia, escribe «provincia de Las Palmas»; igual con
  «isla de…», «municipio de…» o «barrio de…».
- Vecindario y Maspalomas son solo un punto en OpenStreetMap (Vecindario figura como barrio de
  Santa Lucía de Tirajana): salen con la chincheta y el zoom, sin contorno.
- También zonas de fuera (Madrid, Portugal…), si cerca no hay ninguna que se llame igual.

**Misiones (las casas de tus amigos)**
- Cada misión es un círculo de color en el mapa con la foto (o la inicial) de tu amigo. Tócalo
  para ver su ficha: portada, título, amigo, sitio, distancia y qué hay que hacer.
- La **pestaña de la bandera**, en el borde izquierdo, abre el panel **Misiones**, de la más
  cercana a la más lejana.
- **Iniciar misión** calcula la ruta. Al llegar sale el rótulo **«¡Misión completada!»**.
- Para crear una: **Nueva misión** (abajo del panel), o la **bandera** del panel de la ruta, que
  convierte ese destino en misión. En el editor eliges:
  - **Foto del icono**, que se recorta en círculo, y **Portada**, la imagen grande de la ficha
    (opcional). Las dos salen de la galería del móvil.
  - **Amigo**, **título** y **descripción**.
  - **Ubicación**: busca la dirección o pulsa **Elegir en el mapa**, mueve el mapa hasta que la
    chincheta quede en la casa y pulsa **Poner aquí**. Si no le pones nombre, el sitio se llama
    «Casa de» y el nombre de tu amigo.
  - **Color** del círculo.
- **Editar**, en la ficha, cambia todo eso. **Borrar misión** la quita con sus fotos. Si cierras
  el editor sin guardar, te avisa antes de perder los cambios.
- La versión de pruebas (NeonNav dev, sección 9) puede traer misiones de serie en
  `app/src/debug/assets/missions/seed.json`: las añade la primera vez que se abre, y si borras una,
  no vuelve. Esa carpeta no se sube a GitHub ni va en la versión de Google Play, así que una copia
  descargada de GitHub empieza sin misiones. A la de Google Play se le pasan con los datos
  (sección 9).

**Misiones secundarias (tus sitios favoritos)**
- Toca la **estrella** de un sitio, en su ficha (arriba, junto a la X) o en el panel de la ruta, y
  queda en favoritos. Otra vez la estrella, y se quita.
- En el panel **Misiones** (la pestaña de la bandera), debajo de tus misiones, salen como
  **Misiones secundarias**: con el icono de su tipo (o una estrella), la distancia y la dirección,
  de la más cercana a la más lejana. Toca una para ver su ficha y **Cómo llegar**.
- En el **mapa** (el del móvil y el del coche) cada una es un círculo del color del estilo con una
  estrella blanca, más pequeño que el de las misiones; al acercar sale también su nombre. Tócalo
  para ver su ficha. Si el sitio ya es una misión o tu casa, se ve solo ese icono.
- Al llegar, el panel dice **«¡Misión secundaria completada!»**, y también la voz y el coche.
- Los de la **lista de Google** también se guardan, pero sus normas no dejan guardar sus nombres
  ni su dirección: te pide un nombre (empieza con lo que buscaste) y guarda solo su identificador de
  Google y su posición. Esa posición se le vuelve a pedir a Google cada 25 días (deja guardarla 30
  como mucho). Si pasan más de 30 días sin abrir NeonNav, ese favorito no sale hasta que vuelvas a
  abrirlo con conexión.

**Tu casa y tu coche aparcado**
- **Casa**: toca el buscador y pulsa **Añadir casa**, escribe la dirección y elígela en la lista.
  También puedes ir a cualquier sitio (buscándolo o manteniendo pulsado el mapa) y tocar la
  **casa** del panel de la ruta. Si ya tenías casa, te pregunta antes de cambiarla; tocarla sobre
  tu propia casa la quita.
- **Coche**: cada vez que se desconecta Android Auto (al apagar el coche), NeonNav guarda donde
  está el móvil como el sitio del coche, como en el juego. Se puede quitar en **Ajustes**
  (*Guardar dónde aparcas el coche*): entonces no apunta nada y olvida el sitio guardado.
- Los dos salen en el mapa con su icono, un poco más grandes que el resto. Tócalos para ir.
  También salen arriba de la lista del buscador: **Casa** y **Tu coche · Aparcado hoy a las…**.
- En el panel del coche, la **papelera** lo quita del mapa hasta la próxima desconexión.
- Mientras NeonNav está abierto en el coche, el coche aparcado no se pinta, porque vas en él.

  | Estilo                | Casa, coche y moto                                               |
  |-----------------------|------------------------------------------------------------------|
  | GTA VI / GTA VI Noche | Casilla amarilla (casa), azul (coche) y verde (moto)             |
  | GTA V                 | Dibujo morado con contorno negro                                 |
  | Vice '86              | Círculo oscuro con aro y dibujo en cian                          |

**Tu moto u otro coche**
- En **Ajustes → Añadir vehículo** eliges si es moto o coche, un nombre si quieres («Vespa») y su
  **dispositivo Bluetooth**, de los que ya están emparejados con el móvil: el que se conecta solo
  cuando vas en él, como el intercomunicador del casco o el manos libres. Pide el permiso de
  dispositivos cercanos. El coche con Android Auto no hace falta añadirlo.
- Cuando ese dispositivo **se desconecta** (apagas el casco o quitas el contacto), NeonNav entiende
  que te has bajado y lo deja aparcado donde está el móvil en ese momento:
  - **solo**, si has abierto NeonNav en algún momento del viaje (aunque luego la cierres o apagues
    la pantalla) o llevas una ruta. Mientras vas en él hay una notificación («Vas en la moto»), que
    no usa el GPS;
  - **con un toque**, si no la has abierto: al bajarte sale el aviso **«¿Has dejado aquí la moto?»**;
    tócalo, o su botón **Está aquí**, que funciona también con el móvil bloqueado. Es así porque
    Android no deja usar la ubicación a una app cerrada si no tiene el permiso «Permitir siempre».
- **Apaga el casco junto a la moto.** Si te lo llevas encendido hasta casa, apuntará tu casa.
- Mientras no contestes al aviso, sale donde estaba antes, pero como **Vista por última vez…** en vez
  de **Aparcada…**: puede que ya no esté ahí, o que solo hayas encendido y apagado el casco en casa.
- Que el dispositivo **se conecta** solo lo mira con NeonNav abierta. Así te quita la moto del mapa,
  porque vas en ella, y sabe que tiene que esperar a que te bajes. Cerrada no se entera, ni le hace
  falta.
- Sale en el mapa del móvil y del coche, arriba de la lista del buscador (**Tu moto · Aparcada hoy a
  las…**) y en la lista **Mis sitios** del coche. Con la **papelera** del panel de la ruta se olvida
  hasta la próxima vez.
- Mientras vas en él, una ruta no se acaba por llevar 20 minutos parado.
- Si el móvil cierra las apps que no usas, quita NeonNav de esa lista para que le lleguen los avisos
  del Bluetooth (en un Samsung, *Ajustes → Batería → Límites de uso en segundo plano*: que no esté en
  las aplicaciones en suspensión profunda).

**Radares**
- En el mapa salen los **radares fijos y de tramo de toda España**: 2.062 fijos y 329 tramos.
  Cada uno lleva una señal con su límite (si no se sabe, sale solo la cámara). Se ven incluso con
  toda una isla en pantalla, también navegando.
- En Canarias:
  - **Gran Canaria**: los 17 de siempre (GC-1, GC-3, GC-20, tramo de la GC-23, Avenida Marítima,
    Arucas y San José de Las Vegas).
  - **Lanzarote**: 8 fijos (LZ-2 junto al aeropuerto, LZ-30 y LZ-56) y los tramos de la LZ-67
    (Timanfaya) y de la LZ-701.
  - **Tenerife**: 15 fijos y los tramos de la TF-5 y de la TF-655.
  - **Fuerteventura**: 3 fijos. **La Palma**: 5. En La Gomera y El Hierro no hay ninguno.
- Al acercarte a uno **en el sentido que vigila**, unos 20 segundos antes (entre 250 y 900 m):
  - con una ruta puesta, suenan dos notas y la voz dice, por ejemplo, «Radar a 500 metros, límite 100»;
  - arriba sale una tarjeta con la señal, la distancia y la carretera, que se quita al pasarlo
    (la distancia sale en rojo si vas por encima del límite);
  - en el coche sale una tarjeta igual, con los metros bajando, que también se quita al pasarlo
    (si la cierras, ese radar ya no la vuelve a sacar; al acabar el tramo sale «Fin del tramo»
    unos segundos).
- **Justo antes de pasar** por él, a unos 6 segundos (200 m a 120 km/h, 85 m a 50), suenan cuatro
  pitidos cortos. En un tramo, al llegar a su inicio. Si el primer aviso ya salió muy cerca, porque
  acabas de entrar en su calle, no se repite.
- Qué se oye se elige en el altavoz del mapa (ver «En el móvil»): con *Solo radares* suena esto y nada
  más. Los sonidos van por el mismo canal que la voz: bajan la música mientras suenan y salen por el
  casco o los altavoces del coche.
- **Solo suena con una ruta puesta**, también con el móvil bloqueado. Sin ruta, la tarjeta sale igual
  en el mapa del móvil y en el del coche, pero en silencio.
- No avisa a menos de 15 km/h, ni por la otra calzada o una calle paralela.
- **Tramos** (como el de la GC-23, del km 1,4 al 4,0, en un solo sentido): al entrar, la tarjeta
  enseña tu **velocidad media** y lo que queda del tramo. Si la media pasa del límite, se pone en
  rojo y la voz te avisa una vez. Al salir dice la media final. Si en el fin de un tramo empieza
  otro, sigue con el nuevo: «Fin del tramo, media de 58 kilómetros por hora. Empieza otro tramo,
  límite 60».
- **LZ-67 (Timanfaya)**: tiene cuatro cámaras de tramo (km 7,9, 13,5, 16,2 y 20,2). La DGT da dos
  tramos de unos 5,5 km, pero sus datos no casan con esas cámaras, así que NeonNav lleva la media
  entre cada dos seguidas, en los dos sentidos. Si vas bien en cada trozo, vas bien en cualquier
  tramo que midan.
- Con el altavoz *En silencio* tampoco suenan los avisos de radar; la tarjeta sigue saliendo.
- **No están** los radares móviles (de coches de la Guardia Civil, o de las cabinas que cambian de
  sitio) ni las cámaras de semáforo.
- **De dónde salen**:
  - Las listas de la DGT: el informe de cinemómetros (3 de agosto de 2026) y la de radares fijos
    y tramos del Punto de Acceso Nacional (nap.dgt.es, de diciembre de 2025). No traen los de
    Cataluña ni los del País Vasco, que llevan su propio tráfico, ni los de los ayuntamientos.
  - OpenStreetMap: la posición exacta y el límite de cada radar que tiene, y los que no están en
    las listas de la DGT.
  - CartoCiudad (IGN): los puntos kilométricos, para situar los radares que la DGT da solo por su
    km y saber qué sentido vigilan.
  - El sentido sale del km de la DGT (creciente o decreciente) o, si no, de OpenStreetMap. Donde
    están los dos, coinciden 9 de cada 10.
  - Gran Canaria y la LZ-67 están revisadas a mano (13 y 15 de diciembre de 2026). El resto se
    juntó el 15 de diciembre de 2026 sin revisar uno a uno: puede haber alguno algo desplazado o
    con el sentido o el límite mal. Además pueden quedarse anticuados: la DGT pone y quita radares.
- La lista se lee al abrir la app, en segundo plano: los radares salen en el mapa un momento
  después que él.
- Para añadir o quitar uno, edita `app/src/main/assets/radars.json` (un radar por línea) y vuelve
  a compilar (sección 6). Fuera de Gran Canaria, ese cambio se pierde la próxima vez que se
  actualice la lista con los programas de `tools/radares`.
- Para **actualizar la lista** cuando la DGT cambie radares: los programas que la montan y los
  pasos están en `tools/radares/LEEME.md`.
- Avisar de radares con una lista, como hace NeonNav, es legal en España. Lo que está prohibido
  son los detectores y los inhibidores.

**En el coche (Android Auto)**
- **Buscar**: con el coche parado puedes usar el teclado. En marcha, usa el micrófono.
  Sin escribir nada salen los tipos de sitio (**Comida cerca**, **Gasolineras cerca**…): elige
  uno y verás los más cercanos, con la distancia y si están abiertos.
- **Estrella** (**Misiones y sitios**): arriba tu **casa** y la moto u otro coche aparcado (el que
  llevas no, vas en él); luego tus misiones, con la foto de cada amigo; después tus **misiones secundarias** (los favoritos) y destinos recientes, los
  mismos que en el móvil. Con una misión, el botón dice **Iniciar misión** y al llegar sale
  **«¡Misión completada!»** (o **«¡Misión secundaria completada!»** en un favorito).
- Botones del mapa: mover el mapa, centrar, acercar y alejar.
- Durante el guiado: **Salir**, el **altavoz** (cada toque pasa de *Indicaciones completas* a *Solo
  radares* y a *En silencio*) y cambiar el estilo.
- Lo que hagas en el móvil se ve en el coche, y al revés: es la misma navegación.

**Batería**
- Con NeonNav cerrada no hay nada en marcha: ni GPS, ni búsquedas de Bluetooth, ni comprobaciones
  cada cierto tiempo. Android solo la despierta cuando se desconecta un Bluetooth, para apuntar la
  moto, y solo si has añadido algún vehículo: trabaja unas décimas de segundo y se para.
- El GPS solo se usa con NeonNav en pantalla, con el coche conectado o mientras navegas. Con la
  app en segundo plano o detrás de la pantalla de bloqueo, no. Al bajarte de la moto u otro vehículo
  se enciende unos segundos (25 como mucho) para apuntar dónde queda; mientras vas en él, no.
- Parado, el mapa no se vuelve a pintar: el baile del GPS (unos metros, o algo más dentro de
  casa) no mueve la flecha.
- En marcha, la flecha da 60 pasos por segundo en el móvil y 30 en el coche (Android Auto manda
  la pantalla del coche como vídeo, a unas 30 imágenes por segundo). El mapa no pinta más de 60
  imágenes por segundo en el móvil ni de 40 en el coche; antes llegaba a 90-130.
- **El ahorro de batería del móvil puede dejarte sin indicaciones.** En algunos móviles, como los
  Samsung, apaga el GPS en cuanto se apaga la pantalla, también a la app que te está guiando, y
  ninguna app lo puede evitar. Con Android Auto no pasa. NeonNav lo avisa en el panel de la ruta
  (tócalo para ir a quitarlo), en la notificación, con el botón **Quitar el ahorro**, y por voz al
  bloquear el móvil (salvo en silencio). Sin el ahorro, o con la pantalla encendida, guía como siempre.
- Sin GPS, por eso o en un túnel, el móvil solo da posiciones aproximadas, de las antenas y las
  wifis, que fallan cientos de metros. NeonNav no las usa para guiar: el cartel dice **Sin GPS**, la
  flecha espera donde estaba y la ruta sigue en cuanto vuelve la señal.
- Mientras navegas, el GPS va cada segundo aunque la app no se vea: es lo que más gasta. Si una
  ruta se queda puesta sin querer:
  - su notificación sale arriba en la cortina (sin sonido) con el botón **Terminar**;
  - si llevas 20 minutos sin moverte (menos de 150 m) y sin el coche conectado, se acaba sola y
    la voz dice «Ruta terminada: llevabas 20 minutos sin moverte». Con el coche conectado o yendo en
    la moto, nunca.

## 4. Limitaciones

- **Si una calle sale con el sentido al revés, o cortada,** el fallo está en el mapa de OpenStreetMap,
  y se arregla allí, no en la app: en <https://www.openstreetmap.org>, con tu cuenta (*Editar*) o, sin
  cuenta, dejando una nota en esa calle. En Gran Canaria la mitad de las notas se atienden en unos 5
  días (segundo semestre de 2026). El arreglo llega a las rutas uno o dos días después, sin actualizar
  NeonNav.
  Vale lo que hayas visto tú en la calle, o la foto aérea de Grafcan, donde se ven las flechas y los
  STOP pintados. No vale copiarlo de Google Maps: sus condiciones y las de OpenStreetMap lo prohíben.
- **En el coche no está en el menú de apps de Android Auto.** Se abre sola si es la última app de
  navegación que usaste (ver sección 2).
- **No hay tráfico en tiempo real.** Las rutas son por la vía más rápida sin tener en cuenta
  atascos. Tampoco hay límites de velocidad ni carriles. De radares, solo los fijos y los de
  tramo (ver «Radares» en la sección 3).
- **Necesita internet.** El mapa, las búsquedas y las rutas salen de servicios gratuitos basados
  en OpenStreetMap. No piden cuenta ni clave y no tienen coste, pero son públicos: úsalos con
  moderación.

  | Para qué  | Servicio                                              |
  |-----------|-------------------------------------------------------|
  | Mapa      | OpenFreeMap                                           |
  | Relieve   | Terrain Tiles de Mapzen (datos abiertos en AWS)       |
  | Rutas     | Valhalla, en el servidor público de FOSSGIS           |
  | Búsquedas | Photon, de komoot                                     |
  | Sitios cercanos y sus fichas | Nominatim, de OpenStreetMap        |

- **Datos que salen del móvil:**
  - El texto que buscas va a Photon (también la dirección que buscas en el editor de misiones). Desde
    el buscador, también el centro de lo que se ve en el mapa, para que salgan antes los
    resultados de esa zona.
  - Al buscar sitios por tipo o por nombre, o abrir una ficha, Nominatim recibe el tipo o el texto
    buscado y la zona del mapa (o el sitio que abres). Como pide su norma de uso, NeonNav le hace como mucho una consulta por segundo
    y guarda las respuestas unos minutos.
  - Al abrir un pueblo, una isla o una provincia, Nominatim recibe qué zona es (su número en
    OpenStreetMap) para dibujar su contorno.
  - Tu posición y el destino van a Valhalla para calcular la ruta.
  - Al descargar el mapa y el relieve, OpenFreeMap y AWS ven qué zona estás viendo, como pasa con
    cualquier mapa en línea.

  - **Reseñas** abre Google Maps con el nombre y la dirección del sitio.
  - Con la clave de Google, al abrir un sitio Google recibe su nombre y un cuadrado de unos 300 m a
    su alrededor (para saber qué sitio es), y después la petición de su ficha. Tu posición no.
  - Con la clave de Google, al buscar en el móvil Google recibe el texto o el tipo buscado y dónde
    buscar: el rectángulo que se ve en pantalla (si el mapa te sigue, lo que tienes alrededor). Si
    ahí no tiene nada, se le piden los más cercanos al centro de ese rectángulo.
  - Si guardas en favoritos sitios de la lista de Google, cada 25 días Google recibe su
    identificador para dar su posición. El nombre que les pones no sale del móvil.

  No se envía nada más: favoritos, recientes, tu casa, tus vehículos (con el nombre y la dirección de
  su Bluetooth), dónde aparcaste y las misiones con sus fotos se guardan solo en el móvil.
- **Sin clave de Google, las fichas no tienen reseñas ni fotos.** OpenStreetMap no las guarda. Por eso
  el botón **Reseñas** abre el sitio en Google Maps (o pon una clave: ver «Fichas de Google»). Los horarios, teléfonos y webs los añade la comunidad
  de OpenStreetMap: algunos sitios no los tienen, y alguno puede estar desfasado.
- **La lista de Google solo está en el móvil.** En la pantalla del coche las búsquedas siguen
  saliendo de OpenStreetMap. Y los sitios de esa lista no se pueden guardar como casa ni como
  misión, ni van a recientes: las condiciones de Google solo dejan guardar su identificador (y su
  posición 30 días). A favoritos sí van, con el nombre que les pongas.
- Si cambias de app o apagas la pantalla durante el guiado, sigue funcionando gracias a la
  notificación "Navegando".
- **El coche solo se guarda si NeonNav se abrió en la pantalla del coche durante el viaje.**
  Desde ese momento y hasta que se desconecta, NeonNav sigue usando la ubicación aunque en el
  coche tengas otra app delante. Al desconectar:
  - con una posición de los últimos 10 minutos, el coche se queda ahí (en un garaje sin cobertura
    vale la de la entrada);
  - si la última posición es más vieja, el coche se ha movido sin saber a dónde y se quita del mapa;
  - si en todo el viaje no llegó ninguna posición, se queda el sitio de antes.
- **La moto y los otros coches dependen de su Bluetooth.** Si apagas el casco sin bajarte, para
  NeonNav te has bajado. Y si apagas el Bluetooth del móvil con NeonNav cerrada, Android no avisa: lo
  corrige al abrirla. Probado con dos móviles emulados (Android 16), todavía no con un casco de
  verdad.

## 5. Cambiar colores o crear un estilo nuevo

- Los colores de cada estilo están en `app/src/main/assets/themes.json`. Entre otros:

  | Clave                                | Qué pinta                                   |
  |--------------------------------------|---------------------------------------------|
  | `wood`                               | Pinares y bosques                           |
  | `grass`                              | Matorral                                    |
  | `farmland`                           | Cultivos                                    |
  | `rock`                               | Roca                                        |
  | `sand`                               | Playas y dunas                              |
  | `hill_shadow`, `hill_highlight`      | Sombra y luz de las montañas                |
  | `label_peak`                         | Nombres de los picos                        |
  | `route`, `route_casing`              | Ruta y su borde (transparente = sin borde)  |
  | `route_glow`, `route_core`           | Brillo y línea central de la ruta (Vice '86) |
  | `dest`, `dest_stroke`                | Punto del destino y su aro                  |
- Para crear un estilo, copia uno de los bloques, cámbiale el `id`, el `name` y los colores, y
  vuelve a compilar.
- **GTA VI automático** usa los estilos `gta6` (de día) y `gta6_night` (de noche). Si cambias el
  `id` de alguno de los dos, desaparece del botón de capas (ver `AutoTheme.kt`).
- Opcional: `"light"` (como en GTA VI) cambia la luz de los edificios 3D. Con `"intensity"` más
  baja, las fachadas salen más claras. Sin ella se usa la luz normal de MapLibre.
- Opcional: `"route_fade": true` (como en GTA VI y GTA VI Noche) difumina la ruta junto a la
  flecha. Queda mejor con `route_glow` y `route_core` transparentes, `"rgba(0,0,0,0)"`.
- La forma del mapa está en `app/src/main/assets/map_style_template.json`: grosor de carreteras,
  edificios en 3D, etiquetas…
- Iconos de sitios:
  - `"place_icons"` de cada estilo dice cómo se dibujan: `"tile"` (casillas), `"outline"`
    (contorno) o `"blip"` (círculos).
  - Los dibujos y los colores de las casillas están en `app/src/main/assets/place_glyphs.json`
    (`"red"` = tipos con borde rojo).
  - Qué icono lleva cada sitio del mapa lo deciden `PlaceKind.kt` (fichas y búsquedas) y la capa
    `poi-places` de `map_style_template.json` (mapa). Si cambias uno, cambia el otro: una prueba
    avisa si no coinciden.
  - <http://localhost:8765/preview/icons.html> los enseña todos sin compilar (con el servidor de
    abajo en marcha).
  - Qué iconos ganan el hueco cuando se pisan lo decide `symbol-sort-key` en `poi-places`: va por
    4 niveles (los 20 sitios principales de cada zona de 1 km, luego hasta 60, hasta 150 y el
    resto). Usa siempre pocos niveles: MapLibre dibuja aparte cada valor distinto, y ordenando
    sitio a sitio el centro de Las Palmas bajaba a 2 fotogramas por segundo. Una prueba lo
    comprueba.
- **Vista previa en el PC** (sin compilar): en la carpeta del proyecto ejecuta
  ```powershell
  python -m http.server 8765
  ```
  y abre <http://localhost:8765/preview/index.html>. Arriba tienes botones para cambiar de estilo
  y de vista.

- Los dos avisos de los radares los hace `tools/sonidos/avisos.py`, sin muestras ni sonidos de nadie.
  Para cambiarlos, toca sus notas o su volumen y ejecuta `python tools/sonidos/avisos.py` (no hay que
  instalar nada más que Python): los escribe en `app/src/main/res/raw`.

## 6. Compilar de nuevo

Necesitas Android Studio instalado. En la carpeta del proyecto:

```powershell
.\gradlew.bat assembleRelease
```

Si `gradlew` se queja de Java, usa el que trae Android Studio (las pruebas automáticas,
`.\gradlew.bat testDebugUnitTest`, necesitan ese Java 21):

```powershell
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
```

El APK queda en `app\build\outputs\apk\release\app-release.apk`. Para Google Play se compila
`.\gradlew.bat bundleRelease` (sección 9). También puedes abrir la carpeta del proyecto en Android
Studio y darle a ▶ con el móvil conectado: instala la versión de pruebas, que es otra app,
**NeonNav dev**, con sus propios datos (no toca la de Google Play).

Para ver si el mapa va fluido: la versión de pruebas (la que instala ▶ en Android Studio, o
`.\gradlew.bat installDebug`) escribe cada 2 segundos los fotogramas por segundo del mapa del
móvil y del coche. Con el móvil conectado:

```powershell
& "$env:ANDROID_HOME\platform-tools\adb.exe" logcat -s NeonNavFps
```

`fps` son los fotogramas por segundo (60 = fluido) y `prepara` lo que tarda cada uno (por debajo
de 16 ms). La versión normal (`assembleRelease`) no escribe nada.

**En GitHub** (`NeonNav`):
- Está todo el código, los estilos, los iconos y las pruebas. Para compilarlo en otro PC, descárgalo
  (`git clone`), pon la clave en `local.properties` (sección 7) y compila como arriba.
- **No se suben** (están en `.gitignore`): `local.properties`, los APK y los `.aab`, lo compilado
  (`build/`) y las misiones que trae la versión de pruebas (`app/src/debug/assets/missions/`). La
  clave de subida a Google Play ni siquiera está en la carpeta del proyecto (sección 9).
- Para subir cambios: `git add -A`, `git commit -m "qué cambia"` y `git push`.

## 7. Fichas de Google (opcional)

Con una clave de Google, la ficha de cada sitio enseña su ficha de Google (Places UI Kit): fotos,
valoración, reseñas, horario, teléfono y web. Y en el móvil, al buscar sitios (por tipo o por
nombre), la lista de abajo es la de Google (Place Search del UI Kit), con un punto por sitio en el
mapa. Sin clave todo sigue como siempre.

**Poner la clave** (una vez):
1. En tu proyecto de [Google Cloud](https://console.cloud.google.com/), con una cuenta de
   facturación vinculada, activa **Places API (New)** y **Places UI Kit** (APIs y servicios →
   Biblioteca).
2. Crea una clave (Credenciales → Crear credenciales → Clave de API) y restríngela:
   - **Apps para Android**: el paquete y la huella SHA-1 de la firma de cada NeonNav que uses:
     - la de Google Play: `com.neonnav` con la huella de *Play Console → Firma de aplicaciones →
       Clave de firma de la app* (si salen varias, todas);
     - NeonNav dev, la versión de pruebas: `com.neonnav.dev` con la huella de la clave de pruebas
       de tu PC;
     - la que se instala a mano: `com.neonnav` con esa misma huella de la clave de pruebas.

     La huella de la clave de pruebas se mira con:
     ```powershell
     & "C:\Program Files\Android\Android Studio\jbr\bin\keytool.exe" -list -v -keystore "$env:USERPROFILE\.android\debug.keystore" -alias androiddebugkey -storepass android
     ```
   - **APIs**: Places API (New) y Places UI Kit.
3. Si te lo pide, acepta las condiciones para el Espacio Económico Europeo.
4. Escribe una línea `NEONNAV_PLACES_API_KEY=` seguida de tu clave (sin comillas ni espacios) en el
   archivo `local.properties` de la carpeta del proyecto (créalo si no está). Ese archivo no se sube
   a GitHub; **no** la pongas en el `gradle.properties` del proyecto, que sí se sube. También puede ir
   en el `gradle.properties` de tu usuario (`C:\Users\<tú>\.gradle\`), que manda sobre
   `local.properties` y no viaja con el código; este comando lo crea si hace falta y lo abre:
   ```powershell
   New-Item -ItemType Directory -Force "$env:USERPROFILE\.gradle" | Out-Null; if (-not (Test-Path "$env:USERPROFILE\.gradle\gradle.properties")) { New-Item -ItemType File "$env:USERPROFILE\.gradle\gradle.properties" | Out-Null }; notepad "$env:USERPROFILE\.gradle\gradle.properties"
   ```
5. Compila e instala de nuevo (sección 6). La clave va dentro de la app; por eso se restringe a
   NeonNav y a su firma.

**Lo que cuesta** (tarifas de Google de diciembre de 2026):
- Saber qué sitio de Google es uno del mapa: gratis y sin límite (se pide solo su identificador).
- Cada ficha que se enseña es una carga del Places UI Kit: la pequeña al abrir un sitio y otra si
  abres Reseñas.
- Cada búsqueda en la lista de Google (al pulsar buscar o un botón de tipo) es otra carga del Places
  UI Kit, traiga los sitios que traiga. Las posiciones de los puntos del mapa llegan en esa misma
  carga: no hay ninguna consulta aparte. Volver a la lista (al cerrar una ficha o cancelar una ruta)
  no busca otra vez.
  - Si en lo que se ve en pantalla Google no tiene ninguno, se le piden los más cercanos: esa
    búsqueda son dos cargas.
  - **Buscar en esta zona** es una búsqueda nueva: otra carga.
  - Buscar pueblos, islas o provincias no gasta nada: lo hacen Photon y Nominatim.
- Cada favorito de la lista de Google pide su posición una vez cada 25 días: una consulta de
  «Place Details Essentials», que tiene su propio cupo gratis al mes (con unos pocos favoritos, no
  se nota).
- Fichas y listas comparten las 10.000 cargas gratis al mes (tarifa «Places UI Kit Query»); después,
  1 $ cada 1.000.
- Recomendado: en Google Cloud, un límite diario en Places UI Kit (por ejemplo 300: en un mes no
  pasa de las gratis) y una alerta de presupuesto.

**Cuándo no sale** (y queda la ficha de OpenStreetMap):
- Yendo a más de unos 15 km/h: las normas de seguridad vial de Google piden no curiosear sitios con
  el vehículo en marcha. Tampoco sale nunca en la pantalla del coche.
- Si Google no tiene un sitio con ese nombre a menos de unos 150 m, o si falla la conexión.
- La lista de Google tampoco sale en esos casos (a más de unos 15 km/h, o si falla), ni en la
  pantalla del coche, ni para las playas (Google no tiene ese tipo de sitio), ni si Google no
  encuentra nada, ni en pantalla ni cerca: entonces la búsqueda es la de OpenStreetMap.

## 8. Probar Android Auto en el PC (opcional)

La «pantalla de coche» de Google (Desktop Head Unit) muestra en una ventana del PC el
Android Auto de tu móvil. Se maneja con el ratón como si fuera la pantalla táctil del coche.

1. Una sola vez: activa el modo desarrollador y las *Fuentes desconocidas* de Android Auto
   (paso 2 de esta guía).
2. Conecta el móvil al PC por USB, con la depuración USB activada.
3. En el móvil: *Android Auto → ⋮ → Iniciar servidor de unidad principal*.
4. En el PC, abre `tools\android-auto-pc.cmd` con doble clic. La primera vez descarga la
   pantalla de coche de dl.google.com (6,7 MB), comprueba su huella y la deja en el SDK de
   Android.

Por defecto la pantalla es de 1280×720. Con `android-auto-pc.cmd 1080p`, `wide` o `small`
se prueban otros tamaños. Para terminar, cierra la ventana del coche. Si no conecta, repite
el paso 3.

Aquí sale en el menú de apps cualquier NeonNav, también NeonNav dev; en el coche, solo la de
Google Play (ver sección 2). Si la tienes instalada a mano, esta pantalla sirve para recuperarla en
el coche: tócala una vez y cierra la ventana.

**Posición simulada (solo NeonNav dev, la versión de pruebas).** Para probar la navegación o hacer
capturas sin salir de casa, el PC le dice a NeonNav dónde está. Mientras tanto NeonNav no escucha
el GPS del móvil:

```powershell
$adb = "$env:ANDROID_HOME\platform-tools\adb.exe"
& $adb shell am broadcast -n com.neonnav.dev/com.neonnav.debug.SimLocationReceiver --ed lat 28.1306 --ed lon -15.4299 --ef speed 15 --ef bearing 180
& $adb shell am broadcast -n com.neonnav.dev/com.neonnav.debug.SimLocationReceiver --ez stop true
```

La primera pone NeonNav en la Avenida Marítima de Las Palmas, a 15 m/s (54 km/h) hacia el sur;
la velocidad y el rumbo se pueden quitar. Para «conducir», mándala cada segundo con la posición
siguiente. La segunda vuelve al GPS de verdad, igual que cerrar NeonNav del todo. Solo la acepta
adb: las demás apps del móvil no pueden mandarla. La captura del radar y las del coche del README
se hicieron así, con NeonNav abierta.

Con `--ef precision 600`, esa posición simulada es aproximada (600 m), como las de las antenas. Y para
ver cómo llega el GPS de verdad, por ejemplo con la pantalla apagada, `--ez registro true` apunta en
logcat, como `NeonNavGps`, la precisión de cada posición y cuánto tarda (nunca dónde es).

## 9. Instalarla desde Google Play (pruebas internas)

En un coche de verdad, Android Auto solo enseña NeonNav si se instaló desde Google Play. Las
**pruebas internas** de Google Play lo permiten sin publicarla: solo la ven las cuentas de Google
que apuntes (hasta 100), no pasa la revisión de Android Auto y llega al móvil en minutos. Hace falta
una cuenta de desarrollador de Google Play (personal; 25 US$, un solo pago).

**La clave de subida.** Google Play solo acepta NeonNav firmada con tu clave de subida, que está
fuera del proyecto, en `C:\Users\<tú>\.android\neonnav\`: `subida.jks` y, al lado, su contraseña
en `subida.properties`. Guarda una copia de esa carpeta fuera del PC y no la subas a ningún sitio.
Si se pierde, Google deja cambiarla desde *Play Console → Firma de aplicaciones*, pero tarda. En
otro PC, copia la carpeta al mismo sitio, o escribe en `local.properties` una línea
`NEONNAV_UPLOAD_KEY=` con la ruta de `subida.properties`. Sin la clave, la versión normal se firma
con la de pruebas, como antes, y Google Play no la acepta.

**El archivo para subir.** Haz commit de los cambios y compila:

```powershell
.\gradlew.bat bundleRelease
```

Sale en `app\build\outputs\bundle\release\app-release.aab`. Su número de versión es el número de
commits: cada commit lleva uno más alto, como pide Google Play. Dos archivos del mismo commit
llevan el mismo número, y Google Play no acepta el segundo.

**Subirlo, en Play Console.** La primera vez:

1. *Crear aplicación*: NeonNav, español (España), aplicación, gratuita.
2. *Pruebas internas → Testers*: crea una lista con la cuenta de Google del móvil.
3. *Pruebas internas → Crear nueva versión*: deja que Google gestione la clave de firma de la app,
   sube el `.aab` y lánzala.
4. *Configuración avanzada → Factores de forma → Añadir factor de forma → Android Auto*.
5. *Testers → Copiar enlace*. Ábrelo en el móvil, acepta ser tester e instálala desde Google Play.
   La primera vez, el enlace puede tardar unas horas en funcionar.
6. Añade a tu clave de Google la huella de la firma de Google Play (sección 7). Sin ella, las fichas
   y la búsqueda de Google no funcionan en esta versión.

Las siguientes veces basta con el paso 3: la versión nueva le llega al móvil como una
actualización de Google Play.

**NeonNav dev.** La versión de pruebas (▶ en Android Studio, o `.\gradlew.bat installDebug`) es
otra app, `com.neonnav.dev`, con sus propios datos: convive con la de Google Play sin tocarla. Solo
ella lleva las misiones de `seed.json` (sección 3) y acepta la posición simulada (sección 8).

**Si algún día quieres que la moto se apunte siempre sola**, sin el aviso, NeonNav tendría que pedir el
permiso de ubicación «Permitir siempre» (`ACCESS_BACKGROUND_LOCATION`). Google Play pide para eso una
declaración aparte, con un vídeo, también en las pruebas internas, y no deja publicar hasta revisarla.

**Pasar los datos de una NeonNav a otra** (casa, vehículos, favoritos, misiones con sus fotos y
ajustes). Al arrancar, NeonNav copia lo que encuentre en la carpeta
`Android/data/<paquete>/files/importar` del móvil y luego la borra. Esa carpeta lleva dentro
`shared_prefs` (`missions.xml`, `places.xml` y `settings.xml`) y `files/missions` (las fotos), como
la carpeta de datos de la app, y lo que trae sustituye a lo que hubiera. Con la carpeta `importar`
en el PC y la de Google Play abierta una vez antes (así existe su carpeta):

```powershell
$adb = "$env:ANDROID_HOME\platform-tools\adb.exe"
& $adb push importar /sdcard/Android/data/com.neonnav/files/
& $adb shell am force-stop com.neonnav
```

Al volver a abrirla, ya tiene los datos. Solo se pueden sacar los datos de una versión de pruebas,
con `adb exec-out run-as <paquete> tar -cf - shared_prefs files/missions` desde `cmd` (PowerShell
estropea el archivo). La NeonNav instalada a mano no es de pruebas: para sacar los suyos antes de
desinstalarla, se le instala encima una versión de pruebas de `com.neonnav` de antes de que
existiera NeonNav dev, que tiene su misma firma y conserva sus datos.

## 10. Ideas para más adelante

- **Tráfico en tiempo real**: se puede cambiar el cálculo de rutas a Mapbox. Tiene un nivel
  gratuito, pero pide crear una cuenta y una clave.
- Límites de velocidad, indicación de carriles y modo noche automático.
- **Reseñas y fotos dentro de la app**: con el *Places UI Kit* de Google, sus fichas (con reseñas
  y fotos) se pueden enseñar junto a este mapa. Pide crear un proyecto en Google Cloud con
  facturación y una clave. Cada mes trae unas 5.000 fichas con reseñas gratis; después cobra
  por uso.
