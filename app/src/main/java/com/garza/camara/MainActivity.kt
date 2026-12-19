package com.garza.camara

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.io.File
import java.io.FileOutputStream
import java.text.Normalizer

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { Pantalla() } }
    }
}

fun sinAcentos(s: String): String =
    Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")

// Etiquetas genericas de ML Kit -> productos Garza (sugerencia, se confirma
// con un toque). Las especificas van primero; las genericas de comida/plato
// en contexto bascula suelen ser tortilla redonda plana.
val MAPA_ETIQUETAS = linkedMapOf(
    "avocado" to "Aguacate", "onion" to "Cebolla sin rabo",
    "lemon" to "Limones", "lime" to "Limones", "citrus" to "Limones",
    "passion fruit" to "Granada", "chili pepper" to "Chile Verde",
    "pepper" to "Chile Verde", "tomato" to "Jitomate",
    "cheese" to "Queso Fresco Fresco Grande", "egg" to "Huevo San Juan",
    "potato chip" to "Papas Sol", "snack" to "Papas Sol",
    "mushroom" to "Nopales", "leaf vegetable" to "Lechuga",
    "apple" to "Manzana verde", "pear" to "Pera", "peach" to "Durazno",
    "garlic" to "Ajo", "rice" to "Plato Sopa",
    "tortilla" to "Tortillas Tortilla Normal",
    "flatbread" to "Tortillas Tortilla Normal",
    "pancake" to "Tortillas Tortilla Normal",
    "crepe" to "Tortillas Tortilla Normal",
    "bread" to "Tortillas Tortilla Normal",
    "baked goods" to "Tortillas Tortilla Normal",
    "tableware" to "Tortillas Tortilla Normal",
    "plate" to "Tortillas Tortilla Normal",
    "dish" to "Tortillas Tortilla Normal",
    "food" to "Tortillas Tortilla Normal",
    "cuisine" to "Tortillas Tortilla Normal"
)

val FAVORITOS = listOf(
    "Tortillas Tortilla Normal", "Sope Grande", "Gorditas",
    "Largas Larga Chica", "Masa masa para tortillas", "Aguacate",
    "Limones", "Cebolla sin rabo", "Plato Sopa", "Papas Sol"
)

// --- OCR del display Rhino: el display verde sale girado en la foto y el
// peso es el numero con 3 decimales (0.218); precio/total llevan 2. ---
fun girar(bmp: Bitmap, grados: Float): Bitmap {
    if (grados == 0f) return bmp
    val m = Matrix().apply { postRotate(grados) }
    return Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
}

fun contraste(bmp: Bitmap): Bitmap {
    val salida = Bitmap.createBitmap(bmp.width, bmp.height, Bitmap.Config.ARGB_8888)
    val matriz = ColorMatrix(floatArrayOf(
        1.6f, 0f, 0f, 0f, -70f,
        0f, 1.6f, 0f, 0f, -70f,
        0f, 0f, 1.6f, 0f, -70f,
        0f, 0f, 0f, 1f, 0f))
    Canvas(salida).drawBitmap(bmp, 0f, 0f,
        Paint().apply { colorFilter = ColorMatrixColorFilter(matriz) })
    return salida
}

fun candidatosPeso(textos: List<String>): List<Double> {
    val puntaje = mutableMapOf<Double, Int>()
    fun sumar(v: Double, puntos: Int) {
        if (v in 0.02..20.0) puntaje[v] = (puntaje[v] ?: 0) + puntos
    }
    for (texto in textos) {
        // Confusiones tipicas del OCR en displays: O->0, l/I->1
        val limpio = texto.replace('O', '0').replace('o', '0')
            .replace('l', '1').replace('I', '1').replace(" ", "")
        // Peso con 3 decimales: 0.218 / 1,250
        Regex("""(\d{1,2})[.,](\d{3})(?!\d)""").findAll(limpio).forEach {
            val v = "${it.groupValues[1]}.${it.groupValues[2]}".toDoubleOrNull()
            if (v != null) sumar(v, 3 + if (v < 5) 2 else 0)
        }
        // Sin punto leido: 0218 -> 0.218
        Regex("""(?<!\d)0(\d{3})(?!\d)""").findAll(limpio).forEach {
            val v = "0.${it.groupValues[1]}".toDoubleOrNull()
            if (v != null) sumar(v, 2)
        }
        // 2 decimales solo como ultimo recurso (puede ser precio/total)
        Regex("""(\d{1,2})[.,](\d{2})(?!\d)""").findAll(limpio).forEach {
            val v = "${it.groupValues[1]}.${it.groupValues[2]}".toDoubleOrNull()
            if (v != null && v < 2) sumar(v, 1)
        }
    }
    return puntaje.entries.sortedByDescending { it.value }.map { it.key }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Pantalla() {
    val contexto = LocalContext.current
    val dueno = LocalLifecycleOwner.current
    var permiso by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(contexto, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    val pedir = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { permiso = it }
    LaunchedEffect(Unit) { if (!permiso) pedir.launch(Manifest.permission.CAMERA) }

    var captura by remember { mutableStateOf<ImageCapture?>(null) }
    var foto by remember { mutableStateOf<Bitmap?>(null) }
    var textoOcr by remember { mutableStateOf("") }
    var etiquetas by remember { mutableStateOf<List<String>>(emptyList()) }
    var pesos by remember { mutableStateOf<List<Double>>(emptyList()) }
    var pesoTexto by remember { mutableStateOf("") }
    var elegido by remember { mutableStateOf<Producto?>(null) }
    var busqueda by remember { mutableStateOf("") }
    var mensaje by remember { mutableStateOf("Apunta a la bascula con el producto y toca Capturar.") }
    var muestras by remember { mutableStateOf(contarMuestras(contexto.filesDir)) }

    fun analizar(bmp: Bitmap) {
        foto = bmp; elegido = null; pesoTexto = ""; pesos = emptyList()
        textoOcr = "Leyendo display..."; etiquetas = emptyList()
        // OCR en varias rotaciones, original y con contraste
        val variantes = listOf(0f, 90f, 270f).flatMap { g ->
            listOf(girar(bmp, g), contraste(girar(bmp, g)))
        }
        val textos = mutableListOf<String>()
        val reconocedor = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        fun paso(i: Int) {
            if (i >= variantes.size) {
                textoOcr = textos.distinct().joinToString(" | ")
                pesos = candidatosPeso(textos)
                if (pesos.isNotEmpty()) pesoTexto = "%.3f".format(pesos.first())
                if (elegido == null) elegido = sugerirPorTexto(textos.joinToString(" "))
                return
            }
            reconocedor.process(InputImage.fromBitmap(variantes[i], 0))
                .addOnSuccessListener { textos.add(it.text); paso(i + 1) }
                .addOnFailureListener { paso(i + 1) }
        }
        paso(0)
        ImageLabeling.getClient(ImageLabelerOptions.DEFAULT_OPTIONS)
            .process(InputImage.fromBitmap(bmp, 0))
            .addOnSuccessListener { lista ->
                etiquetas = lista.map { "${it.text} ${(it.confidence * 100).toInt()}%" }
                if (elegido == null) {
                    val porConfianza = lista.sortedByDescending { it.confidence }
                    // Primero etiquetas especificas, luego genericas
                    val orden = porConfianza.filter { it.text.lowercase() !in
                        setOf("food", "tableware", "plate", "dish", "cuisine", "mobile phone") } +
                        porConfianza.filter { it.text.lowercase() in
                        setOf("food", "tableware", "plate", "dish", "cuisine") }
                    for (et in orden) {
                        val nombre = MAPA_ETIQUETAS[et.text.lowercase()] ?: continue
                        elegido = CATALOGO.firstOrNull { it.nombre == nombre }
                        if (elegido != null) break
                    }
                }
            }
    }

    val peso = pesoTexto.replace(',', '.').toDoubleOrNull() ?: 0.0
    val total = elegido?.let { if (it.porPeso) peso * it.precio else it.precio } ?: 0.0

    Column(Modifier.fillMaxSize().background(Color.Black).padding(12.dp)) {
        Text("Garza Camara (prototipo)", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Text("Muestras de entrenamiento guardadas: $muestras", color = Color.LightGray, fontSize = 13.sp)
        Spacer(Modifier.height(8.dp))

        if (!permiso) {
            Button(onClick = { pedir.launch(Manifest.permission.CAMERA) }) { Text("Permitir camara") }
        } else if (foto == null) {
            AndroidView(
                factory = { ctx ->
                    val vista = PreviewView(ctx)
                    val futuro = ProcessCameraProvider.getInstance(ctx)
                    futuro.addListener({
                        val proveedor = futuro.get()
                        val previa = Preview.Builder().build().also { it.setSurfaceProvider(vista.surfaceProvider) }
                        val cap = ImageCapture.Builder().build()
                        captura = cap
                        proveedor.unbindAll()
                        proveedor.bindToLifecycle(dueno, CameraSelector.DEFAULT_BACK_CAMERA, previa, cap)
                    }, ContextCompat.getMainExecutor(ctx))
                    vista
                },
                modifier = Modifier.fillMaxWidth().weight(1f)
            )
            Spacer(Modifier.height(8.dp))
            Button(onClick = {
                val archivo = File(contexto.cacheDir, "captura.jpg")
                captura?.takePicture(ImageCapture.OutputFileOptions.Builder(archivo).build(),
                    ContextCompat.getMainExecutor(contexto),
                    object : ImageCapture.OnImageSavedCallback {
                        override fun onImageSaved(r: ImageCapture.OutputFileResults) {
                            BitmapFactory.decodeFile(archivo.absolutePath)?.let { analizar(it) }
                        }
                        override fun onError(e: ImageCaptureException) { mensaje = "Error de camara: ${e.message}" }
                    })
            }, modifier = Modifier.fillMaxWidth().height(56.dp)) { Text("Capturar", fontSize = 18.sp) }
        } else {
            // Zona con scroll: todo alcanzable
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                Image(foto!!.asImageBitmap(), contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxWidth().height(170.dp))
                Spacer(Modifier.height(6.dp))
                if (etiquetas.isNotEmpty())
                    Text("La camara ve: ${etiquetas.joinToString(", ")}",
                        color = Color.LightGray, fontSize = 12.sp)
                if (textoOcr.isNotBlank())
                    Text("Texto leido: ${textoOcr.replace("\n", " | ")}",
                        color = Color.Gray, fontSize = 11.sp)
                Spacer(Modifier.height(10.dp))
                Text("Peso (kg) - tocalo si el OCR se equivoco:", color = Color.White)
                OutlinedTextField(pesoTexto, { pesoTexto = it },
                    modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    textStyle = LocalTextStyle.current.copy(fontSize = 22.sp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color.White, unfocusedTextColor = Color.White))
                if (pesos.size > 1) {
                    Spacer(Modifier.height(4.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        pesos.take(6).forEach { p ->
                            OutlinedButton(onClick = { pesoTexto = "%.3f".format(p) }) {
                                Text("%.3f".format(p))
                            }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text("Producto sugerido (toca para corregir):", color = Color.White)
                elegido?.let {
                    Text("★ ${it.nombre}  \$${"%.2f".format(it.precio)}${if (it.porPeso) "/kg" else " pza"}",
                        color = Color.Yellow, fontSize = 17.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(vertical = 4.dp))
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FAVORITOS.forEach { nombre ->
                        val prod = CATALOGO.firstOrNull { it.nombre == nombre }
                        if (prod != null) OutlinedButton(onClick = { elegido = prod }) {
                            Text(prod.nombre.substringBefore(" Tortilla")
                                .substringBefore(" Larga").substringBefore(" masa"),
                                fontSize = 12.sp)
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(busqueda, { busqueda = it },
                    placeholder = { Text("Buscar otro producto") },
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color.White, unfocusedTextColor = Color.White))
                val filtrados = if (busqueda.isBlank()) emptyList() else CATALOGO.filter {
                    sinAcentos(it.nombre).contains(sinAcentos(busqueda))
                }.take(15)
                filtrados.forEach { prod ->
                    Text("${prod.nombre}  \$${"%.2f".format(prod.precio)}${if (prod.porPeso) "/kg" else " pza"}",
                        color = Color.White,
                        modifier = Modifier.fillMaxWidth()
                            .clickable { elegido = prod; busqueda = "" }.padding(10.dp))
                }
                Spacer(Modifier.height(16.dp))
            }
            // Total y botones fijos abajo, siempre visibles
            Text("Total con precio de catalogo: \$${"%.2f".format(total)}",
                color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(vertical = 6.dp))
            Button(onClick = {
                val prod = elegido
                if (prod != null && foto != null) {
                    guardarMuestra(contexto.filesDir, foto!!, prod, peso)
                    muestras = contarMuestras(contexto.filesDir)
                    mensaje = "Guardado para entrenamiento: ${prod.nombre}."
                } else mensaje = "Elige primero el producto."
                if (prod != null) {
                    foto = null; elegido = null; busqueda = ""
                    textoOcr = ""; etiquetas = emptyList(); pesos = emptyList()
                }
            }, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                Text("Confirmar y guardar para entrenamiento")
            }
            OutlinedButton(onClick = { foto = null; elegido = null },
                modifier = Modifier.fillMaxWidth()) { Text("Descartar y repetir") }
        }
        Spacer(Modifier.height(6.dp))
        Text(mensaje, color = Color.LightGray, fontSize = 13.sp)
    }
}

fun sugerirPorTexto(texto: String): Producto? {
    val t = sinAcentos(texto)
    val claves = listOf(
        "guzman" to "Tortillas de Harina Tort Harina Grande",
        "harina" to "Tortillas de Harina Tort Harina Grande",
        "tubi" to "Papas Sol", "epura" to "Garrafón Epura"
    )
    for ((clave, nombre) in claves) {
        if (t.contains(clave)) return CATALOGO.firstOrNull { it.nombre == nombre }
    }
    return null
}

fun guardarMuestra(raiz: File, bmp: Bitmap, prod: Producto, peso: Double) {
    val carpeta = File(raiz, "dataset/${sinAcentos(prod.nombre).replace(" ", "_")}")
    carpeta.mkdirs()
    val archivo = File(carpeta, "${System.currentTimeMillis()}.jpg")
    FileOutputStream(archivo).use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
    File(raiz, "dataset/etiquetas.csv").appendText(
        "${archivo.name},${prod.nombre},$peso,${System.currentTimeMillis()}\n")
}

fun contarMuestras(raiz: File): Int {
    val carpeta = File(raiz, "dataset")
    if (!carpeta.exists()) return 0
    return carpeta.walkTopDown().count { it.isFile && it.extension == "jpg" }
}
