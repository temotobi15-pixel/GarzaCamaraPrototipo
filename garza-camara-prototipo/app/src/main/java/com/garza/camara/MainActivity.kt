package com.garza.camara

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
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

// Etiquetas genericas de ML Kit -> productos Garza. Es una SUGERENCIA:
// el clasificador generico no conoce sope/gordita/larga; para eso
// se junta el dataset en modo entrenamiento.
val MAPA_ETIQUETAS = mapOf(
    "avocado" to "Aguacate", "onion" to "Cebolla sin rabo",
    "lemon" to "Limones", "lime" to "Limones", "citrus" to "Limones",
    "tortilla" to "Tortillas Tortilla Normal", "flatbread" to "Tortillas Tortilla Normal",
    "bread" to "Tortillas Tortilla Normal", "rice" to "Plato Sopa",
    "passion fruit" to "Granada", "chili pepper" to "Chile Verde",
    "pepper" to "Chile Verde", "tomato" to "Jitomate",
    "cheese" to "Queso Fresco Fresco Grande", "egg" to "Huevo San Juan",
    "snack" to "Papas Sol", "potato chip" to "Papas Sol",
    "mushroom" to "Nopales", "leaf vegetable" to "Lechuga",
    "apple" to "Manzana verde", "pear" to "Pera", "peach" to "Durazno",
    "garlic" to "Ajo", "corn" to "Totopos", "bean" to "Frijol Cocido 1 litro"
)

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
        foto = bmp
        val imagen = InputImage.fromBitmap(bmp, 0)
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS).process(imagen)
            .addOnSuccessListener { resultado ->
                textoOcr = resultado.text
                pesos = Regex("""\d+[.,]\d{2,3}""").findAll(resultado.text)
                    .mapNotNull { it.value.replace(',', '.').toDoubleOrNull() }
                    .filter { it in 0.02..20.0 }.distinct().toList()
                if (pesos.isNotEmpty()) pesoTexto = pesos.first().toString()
                sugerirPorTexto(resultado.text)?.let { elegido = it }
            }
        ImageLabeling.getClient(ImageLabelerOptions.DEFAULT_OPTIONS).process(imagen)
            .addOnSuccessListener { lista ->
                etiquetas = lista.map { "${it.text} ${(it.confidence * 100).toInt()}%" }
                if (elegido == null) {
                    for (et in lista) {
                        val nombre = MAPA_ETIQUETAS[et.text.lowercase()] ?: continue
                        elegido = CATALOGO.firstOrNull { it.nombre == nombre }
                        if (elegido != null) break
                    }
                }
            }
    }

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
                modifier = Modifier.fillMaxWidth().height(420.dp)
            )
            Spacer(Modifier.height(8.dp))
            Button(onClick = {
                val archivo = File(contexto.cacheDir, "captura.jpg")
                val opciones = ImageCapture.OutputFileOptions.Builder(archivo).build()
                captura?.takePicture(opciones, ContextCompat.getMainExecutor(contexto),
                    object : ImageCapture.OnImageSavedCallback {
                        override fun onImageSaved(r: ImageCapture.OutputFileResults) {
                            BitmapFactory.decodeFile(archivo.absolutePath)?.let { analizar(it) }
                        }
                        override fun onError(e: ImageCaptureException) { mensaje = "Error de camara: ${e.message}" }
                    })
            }, modifier = Modifier.fillMaxWidth()) { Text("Capturar") }
        } else {
            Column(Modifier.weight(1f)) {
                Image(foto!!.asImageBitmap(), contentDescription = null,
                    modifier = Modifier.fillMaxWidth().height(260.dp))
                if (etiquetas.isNotEmpty())
                    Text("La camara ve: ${etiquetas.joinToString(", ")}", color = Color.LightGray, fontSize = 13.sp)
                if (textoOcr.isNotBlank())
                    Text("Texto leido: ${textoOcr.replace("\n", " | ")}", color = Color.LightGray, fontSize = 13.sp)
                Spacer(Modifier.height(8.dp))
                Text("Peso (kg) - tocalo si el OCR se equivoco:", color = Color.White)
                Row {
                    OutlinedTextField(pesoTexto, { pesoTexto = it }, modifier = Modifier.weight(1f),
                        colors = OutlinedTextFieldDefaults.colors(focusedTextColor = Color.White, unfocusedTextColor = Color.White))
                }
                Row {
                    pesos.forEach { p ->
                        OutlinedButton(onClick = { pesoTexto = p.toString() }) { Text("$p") }
                        Spacer(Modifier.width(6.dp))
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text("Producto sugerido (toca para corregir):", color = Color.White)
                OutlinedTextField(busqueda, { busqueda = it },
                    placeholder = { Text(elegido?.nombre ?: "Buscar producto") },
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(focusedTextColor = Color.White, unfocusedTextColor = Color.White))
                val filtrados = CATALOGO.filter {
                    busqueda.isBlank() || sinAcentos(it.nombre).contains(sinAcentos(busqueda))
                }.take(30)
                LazyColumn(Modifier.weight(1f)) {
                    items(filtrados) { prod ->
                        val marca = if (prod == elegido) "★ " else ""
                        Text("$marca${prod.nombre}  \$${"%.2f".format(prod.precio)}${if (prod.porPeso) "/kg" else " pza"}",
                            color = if (prod == elegido) Color.Yellow else Color.White,
                            modifier = Modifier.fillMaxWidth().clickable { elegido = prod; busqueda = "" }.padding(8.dp))
                    }
                }
                val peso = pesoTexto.replace(',', '.').toDoubleOrNull() ?: 0.0
                val total = elegido?.let { if (it.porPeso) peso * it.precio else it.precio } ?: 0.0
                Text("Total con precio de catalogo: \$${"%.2f".format(total)}",
                    color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                Button(onClick = {
                    val prod = elegido
                    if (prod != null && foto != null) {
                        guardarMuestra(contexto.filesDir, foto!!, prod, peso)
                        muestras = contarMuestras(contexto.filesDir)
                        mensaje = "Guardado para entrenamiento: ${prod.nombre}."
                    }
                    foto = null; elegido = null; busqueda = ""; textoOcr = ""; etiquetas = emptyList(); pesos = emptyList()
                }, modifier = Modifier.fillMaxWidth()) { Text("Confirmar y guardar para entrenamiento") }
                OutlinedButton(onClick = { foto = null; elegido = null },
                    modifier = Modifier.fillMaxWidth()) { Text("Descartar y repetir") }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(mensaje, color = Color.LightGray, fontSize = 13.sp)
    }
}

fun sugerirPorTexto(texto: String): Producto? {
    val t = sinAcentos(texto)
    val claves = listOf(
        "guzman" to "Tortillas de Harina Tort Harina Grande",
        "harina" to "Tortillas de Harina Tort Harina Grande",
        "sol" to "Papas Sol", "tubi" to "Papas Sol",
        "epura" to "Garrafon Epura", "garrafon" to "Garrafon Epura"
    )
    for ((clave, nombre) in claves) {
        if (t.contains(clave)) return CATALOGO.firstOrNull { sinAcentos(it.nombre) == sinAcentos(nombre) }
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
