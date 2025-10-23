// MainActivity.kt - Updated with TensorFlow Lite anime generation
package com.example.anime_dummy

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.lifecycleScope
import com.example.anime_dummy.databinding.ActivityMainBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import kotlin.math.sqrt
import kotlin.math.pow
import kotlin.math.exp
import kotlin.math.abs
import org.tensorflow.lite.Interpreter
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.io.FileInputStream
import java.nio.channels.FileChannel
import java.net.URL
import android.content.res.AssetManager
import android.util.Log
import java.lang.Math.pow

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private var selectedImageUri: Uri? = null
    private var currentPhotoPath: String? = null
    private var tfliteInterpreter: Interpreter? = null
    private var selectedModelName: String? = null
    
    companion object {
        private const val MODEL_INPUT_SIZE = 512  // Increased for maximum quality
//        private const val MODEL_NAME = "lite_model_cartoongan.tflite"
//        private const val MODEL_NAME = "animegan_v3_37.tflite"
//        private const val MODEL_NAME = "animegan_v3_hayao_36_int8.tflite"
        private const val MODEL_NAME_PRIMARY = "animegan_v3_hayao_36_fp16.tflite"
        private const val MODEL_NAME_SECONDARY = "animegan_v3_36.tflite"
        private const val MODEL_NAME_TERTIARY = "lite_model_cartoongan.tflite"
    }

    private val cameraLauncher = registerForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { success ->
        if (success) {
            currentPhotoPath?.let { path ->
                selectedImageUri = Uri.fromFile(File(path))
                displayImage(selectedImageUri!!)
            }
        }
    }

    private val galleryLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        uri?.let {
            selectedImageUri = it
            displayImage(it)
        }
    }

    private val cameraPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            openCamera()
        } else {
            Toast.makeText(this, "Camera permission denied", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupListeners()
        initializeTensorFlowLite()
    }
    
    private fun initializeTensorFlowLite() {
        lifecycleScope.launch {
            try {
                val modelNames = listOf(MODEL_NAME_PRIMARY, MODEL_NAME_SECONDARY, MODEL_NAME_TERTIARY)
                for (name in modelNames) {
                    val buf = loadModelFile(name)
                    if (buf != null) {
                        val options = Interpreter.Options().apply {
                            setNumThreads(4)
                            setUseNNAPI(true)
                            // If your TFLite version supports it:
                            setUseXNNPACK(true)
                        }
                        tfliteInterpreter = Interpreter(buf, options)
                        selectedModelName = name
                        Toast.makeText(this@MainActivity, "Model loaded: $name", Toast.LENGTH_SHORT).show()
                        break
                    }
                }
            } catch (e: Exception) {
                tfliteInterpreter = null
                Toast.makeText(this@MainActivity, "Model loading failed: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private suspend fun loadModelFile(MODEL_NAME: String): ByteBuffer? = withContext(Dispatchers.IO) {
        // First try to load from assets
        try {
            Log.d("MainActivityTAG", "Attempting to load model file: $MODEL_NAME from assets")
            val assetManager = assets

            // List all files in assets to debug
            val assetFiles = assetManager.list("")
            Log.d("MainActivityTAG", "Available files in assets: ${assetFiles?.joinToString(", ")}")

            val fileDescriptor = assetManager.openFd(MODEL_NAME)
            Log.d("MainActivityTAG", "File descriptor obtained for $MODEL_NAME")

            val inputStream = FileInputStream(fileDescriptor.fileDescriptor)
            val fileChannel = inputStream.channel
            val startOffset = fileDescriptor.startOffset
            val declaredLength = fileDescriptor.declaredLength

            Log.d("MainActivityTAG", "Model file details - Start offset: $startOffset, Length: $declaredLength")

            val buffer = fileChannel.map(FileChannel.MapMode.READ_ONLY, startOffset, declaredLength)
            Log.d("MainActivityTAG", "Model buffer created successfully with capacity: ${buffer.capacity()}")

            return@withContext buffer
        } catch (e: Exception) {
            Log.e("MainActivityTAG", "Failed to load model file $MODEL_NAME: ${e.message}", e)
            // Model file not found - return null instead of creating invalid buffer
            return@withContext null
        }
    }



    private fun setupListeners() {
        binding.btnCamera.setOnClickListener {
            checkCameraPermission()
        }

        binding.btnGallery.setOnClickListener {
            galleryLauncher.launch("image/*")
        }

        binding.btnGenerate.setOnClickListener {
            selectedImageUri?.let { uri ->
                generateAnimeImage(uri)
            } ?: Toast.makeText(this, "Please select an image first", Toast.LENGTH_SHORT).show()
        }

        binding.btnSave.setOnClickListener {
            saveGeneratedImage()
        }
    }

    private fun checkCameraPermission() {
        when {
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.CAMERA
            ) == PackageManager.PERMISSION_GRANTED -> {
                openCamera()
            }
            else -> {
                cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
            }
        }
    }

    private fun openCamera() {
        val photoFile = createImageFile()
        photoFile?.let { file ->
            currentPhotoPath = file.absolutePath
            val photoUri = FileProvider.getUriForFile(
                this,
                "${packageName}.fileprovider",
                file
            )
            cameraLauncher.launch(photoUri)
        }
    }

    private fun createImageFile(): File? {
        return try {
            val storageDir = getExternalFilesDir(null)
            File.createTempFile(
                "JPEG_${System.currentTimeMillis()}_",
                ".jpg",
                storageDir
            )
        } catch (e: IOException) {
            null
        }
    }

    private fun displayImage(uri: Uri) {
        binding.ivOriginal.setImageURI(uri)
        binding.ivAnime.setImageDrawable(null)
        binding.btnGenerate.isEnabled = true
        binding.btnSave.isEnabled = false
    }

    private fun generateAnimeImage(uri: Uri) {
        binding.progressBar.visibility = android.view.View.VISIBLE
        binding.btnGenerate.isEnabled = false

        lifecycleScope.launch {
            try {
                val bitmap = uriToBitmap(uri)
                Log.d("MainActivityTAG", "Processing image with interpreter: ${if (tfliteInterpreter != null) "AI Model" else "Fallback"}")

                val animeBitmap = if (tfliteInterpreter != null) {
                    // Use TensorFlow Lite model for better results
                    Log.d("MainActivityTAG", "Using TensorFlow Lite model for processing")
                    processWithTensorFlowLite(bitmap)
                } else {
                    // Fallback to optimized traditional method
                    Log.d("MainActivityTAG", "Using fallback enhanced processing")
                    applyOptimizedAnimeEffect(bitmap)
                }

                binding.ivAnime.setImageBitmap(animeBitmap)
                binding.btnSave.isEnabled = true

                val processingMethod = if (tfliteInterpreter != null) "🤖 AI Model" else "🎨 Enhanced Processing"
                Toast.makeText(this@MainActivity, "✅ Anime generated using $processingMethod!", Toast.LENGTH_SHORT).show()

            } catch (e: Exception) {
                Toast.makeText(
                    this@MainActivity,
                    "Error: ${e.message}",
                    Toast.LENGTH_SHORT
                ).show()
            } finally {
                binding.progressBar.visibility = android.view.View.GONE
                binding.btnGenerate.isEnabled = true
            }
        }
    }

    private suspend fun uriToBitmap(uri: Uri): Bitmap = withContext(Dispatchers.IO) {
        contentResolver.openInputStream(uri)?.use { inputStream ->
            BitmapFactory.decodeStream(inputStream)
        } ?: throw IOException("Cannot open image")
    }

    private suspend fun processWithTensorFlowLite(bitmap: Bitmap): Bitmap = withContext(Dispatchers.Default) {
        try {
            Log.d("MainActivityTAG", "Starting TensorFlow Lite processing with model: $selectedModelName")

            // Resize input image to model requirements (256x256 for AnimeGAN)
            val resized = Bitmap.createScaledBitmap(bitmap, MODEL_INPUT_SIZE, MODEL_INPUT_SIZE, true)
            Log.d("MainActivityTAG", "Image resized to ${MODEL_INPUT_SIZE}x${MODEL_INPUT_SIZE}")

            // Determine if this is an AnimeGAN model (requires [-1,1] normalization)
            val isAnimeGAN = selectedModelName?.contains("animegan", ignoreCase = true) == true
            Log.d("MainActivityTAG", "Using AnimeGAN normalization: $isAnimeGAN")

            // Prepare input buffer with correct shape [1, height, width, channels]
            val inputBuffer = ByteBuffer.allocateDirect(4 * 1 * MODEL_INPUT_SIZE * MODEL_INPUT_SIZE * 3)
            inputBuffer.order(ByteOrder.nativeOrder())

            // Convert bitmap to input tensor with proper normalization
            val pixels = IntArray(MODEL_INPUT_SIZE * MODEL_INPUT_SIZE)
            resized.getPixels(pixels, 0, MODEL_INPUT_SIZE, 0, 0, MODEL_INPUT_SIZE, MODEL_INPUT_SIZE)

            Log.d("MainActivityTAG", "Converting pixels to tensor format with proper normalization")
            for (pixel in pixels) {
                val r = (pixel shr 16 and 0xFF)
                val g = (pixel shr 8 and 0xFF)
                val b = (pixel and 0xFF)
                
                if (isAnimeGAN) {
                    // AnimeGAN models expect [-1, 1] normalization
                    inputBuffer.putFloat(r / 127.5f - 1.0f)
                    inputBuffer.putFloat(g / 127.5f - 1.0f)
                    inputBuffer.putFloat(b / 127.5f - 1.0f)
                } else {
                    // CartoonGAN expects [0, 1] normalization
                    inputBuffer.putFloat(r / 255.0f)
                    inputBuffer.putFloat(g / 255.0f)
                    inputBuffer.putFloat(b / 255.0f)
                }
            }

            // Prepare output buffer with correct shape
            val outputBuffer = ByteBuffer.allocateDirect(4 * 1 * MODEL_INPUT_SIZE * MODEL_INPUT_SIZE * 3)
            outputBuffer.order(ByteOrder.nativeOrder())

            Log.d("MainActivityTAG", "Running inference...")
            // Run inference
            tfliteInterpreter?.run(inputBuffer, outputBuffer)
            Log.d("MainActivityTAG", "Inference completed successfully")

            // Convert output back to bitmap with proper denormalization
            outputBuffer.rewind()
            val outputPixels = IntArray(MODEL_INPUT_SIZE * MODEL_INPUT_SIZE)

            Log.d("MainActivityTAG", "Converting output tensor to bitmap with enhanced processing")
            for (i in outputPixels.indices) {
                val rFloat = outputBuffer.float
                val gFloat = outputBuffer.float
                val bFloat = outputBuffer.float
                
                val r = if (isAnimeGAN) {
                    // Denormalize from [-1, 1] to [0, 255] with slight color enhancement
                    ((rFloat + 1.0f) * 127.5f * 1.02f).toInt().coerceIn(0, 255)
                } else {
                    // Denormalize from [0, 1] to [0, 255]
                    (rFloat * 255.0f).toInt().coerceIn(0, 255)
                }
                
                val g = if (isAnimeGAN) {
                    ((gFloat + 1.0f) * 127.5f * 1.01f).toInt().coerceIn(0, 255)
                } else {
                    (gFloat * 255.0f).toInt().coerceIn(0, 255)
                }
                
                val b = if (isAnimeGAN) {
                    ((bFloat + 1.0f) * 127.5f * 1.03f).toInt().coerceIn(0, 255)
                } else {
                    (bFloat * 255.0f).toInt().coerceIn(0, 255)
                }
                
                outputPixels[i] = (255 shl 24) or (r shl 16) or (g shl 8) or b
            }

            val outputBitmap = Bitmap.createBitmap(MODEL_INPUT_SIZE, MODEL_INPUT_SIZE, Bitmap.Config.ARGB_8888)
            outputBitmap.setPixels(outputPixels, 0, MODEL_INPUT_SIZE, 0, 0, MODEL_INPUT_SIZE, MODEL_INPUT_SIZE)

            // Apply high-quality post-processing for clean, beautiful anime results
            val enhancedBitmap = applyHighQualityAnimePostProcessing(outputBitmap)
            
            // Scale back to original size with high-quality scaling
            val finalBitmap = Bitmap.createScaledBitmap(enhancedBitmap, bitmap.width, bitmap.height, true)
            Log.d("MainActivityTAG", "High-quality TensorFlow Lite processing completed successfully")
            
            finalBitmap
            
        } catch (e: Exception) {
            Log.e("MainActivityTAG", "TensorFlow Lite processing failed: ${e.message}", e)
            // Fallback to traditional method if TensorFlow Lite fails
            applyOptimizedAnimeEffect(bitmap)
        }
    }

    private suspend fun applyOptimizedAnimeEffect(bitmap: Bitmap): Bitmap = withContext(Dispatchers.Default) {
        // Optimized version with reduced processing for faster results
        val width = bitmap.width
        val height = bitmap.height
        val outputBitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)

        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)

        // Step 1: Fast bilateral filter with smaller radius for speed
        val smoothed = fastBilateralFilter(pixels, width, height, 2, 25.0, 25.0)

        // Step 2: Enhanced color processing for anime look
        val enhanced = enhanceColorsOptimized(smoothed, 1.5f, 1.15f)

        // Step 3: Color quantization with fewer levels for speed
        val quantized = colorQuantization(enhanced, 6)

        // Step 4: Simple edge enhancement
        val edgeEnhanced = simpleEdgeEnhancement(quantized, width, height)

        outputBitmap.setPixels(edgeEnhanced, 0, width, 0, 0, width, height)
        outputBitmap
    }

    private fun fastBilateralFilter(
        pixels: IntArray,
        width: Int,
        height: Int,
        radius: Int,
        sigmaColor: Double,
        sigmaSpace: Double
    ): IntArray {
        val result = IntArray(pixels.size)

        // Process every 2nd pixel for speed, then interpolate
        for (y in 0 until height step 2) {
            for (x in 0 until width step 2) {
                var sumR = 0.0
                var sumG = 0.0
                var sumB = 0.0
                var sumWeight = 0.0

                val centerPixel = pixels[y * width + x]
                val centerR = (centerPixel shr 16) and 0xFF
                val centerG = (centerPixel shr 8) and 0xFF
                val centerB = centerPixel and 0xFF

                for (ky in -radius..radius step 2) {
                    for (kx in -radius..radius step 2) {
                        val ny = (y + ky).coerceIn(0, height - 1)
                        val nx = (x + kx).coerceIn(0, width - 1)

                        val pixel = pixels[ny * width + nx]
                        val r = (pixel shr 16) and 0xFF
                        val g = (pixel shr 8) and 0xFF
                        val b = pixel and 0xFF

                        val colorDist = abs(r - centerR) + abs(g - centerG) + abs(b - centerB)
                        val spaceDist = abs(kx) + abs(ky)

                        val weight = exp(-colorDist / sigmaColor - spaceDist / sigmaSpace)

                        sumR += r * weight
                        sumG += g * weight
                        sumB += b * weight
                        sumWeight += weight
                    }
                }

                if (sumWeight > 0) {
                    val finalR = (sumR / sumWeight).toInt().coerceIn(0, 255)
                    val finalG = (sumG / sumWeight).toInt().coerceIn(0, 255)
                    val finalB = (sumB / sumWeight).toInt().coerceIn(0, 255)
                    result[y * width + x] = (255 shl 24) or (finalR shl 16) or (finalG shl 8) or finalB
                }
            }
        }

        // Fill in the gaps with simple interpolation
        for (y in 0 until height) {
            for (x in 0 until width) {
                if (result[y * width + x] == 0) {
                    result[y * width + x] = pixels[y * width + x]
                }
            }
        }

        return result
    }

    private fun enhanceColorsOptimized(pixels: IntArray, saturation: Float, brightness: Float): IntArray {
        val result = IntArray(pixels.size)

        for (i in pixels.indices) {
            val pixel = pixels[i]
            val r = (pixel shr 16) and 0xFF
            val g = (pixel shr 8) and 0xFF
            val b = pixel and 0xFF

            // Fast color enhancement without HSV conversion
            val newR = (r * brightness * saturation).toInt().coerceIn(0, 255)
            val newG = (g * brightness).toInt().coerceIn(0, 255)
            val newB = (b * brightness * 0.9f).toInt().coerceIn(0, 255)

            result[i] = (255 shl 24) or (newR shl 16) or (newG shl 8) or newB
        }

        return result
    }

    private fun simpleEdgeEnhancement(pixels: IntArray, width: Int, height: Int): IntArray {
        val result = pixels.copyOf()

        for (y in 1 until height - 1) {
            for (x in 1 until width - 1) {
                val center = pixels[y * width + x]
                val top = pixels[(y - 1) * width + x]
                val bottom = pixels[(y + 1) * width + x]
                val left = pixels[y * width + (x - 1)]
                val right = pixels[y * width + (x + 1)]

                val centerGray = ((center shr 16 and 0xFF) + (center shr 8 and 0xFF) + (center and 0xFF)) / 3
                val avgGray = (((top shr 16 and 0xFF) + (top shr 8 and 0xFF) + (top and 0xFF)) / 3 +
                              ((bottom shr 16 and 0xFF) + (bottom shr 8 and 0xFF) + (bottom and 0xFF)) / 3 +
                              ((left shr 16 and 0xFF) + (left shr 8 and 0xFF) + (left and 0xFF)) / 3 +
                              ((right shr 16 and 0xFF) + (right shr 8 and 0xFF) + (right and 0xFF)) / 3) / 4

                if (kotlin.math.abs(centerGray - avgGray) > 30) {
                    // Enhance edge
                    val r = ((center shr 16 and 0xFF) * 0.8).toInt()
                    val g = ((center shr 8 and 0xFF) * 0.8).toInt()
                    val b = ((center and 0xFF) * 0.8).toInt()
                    result[y * width + x] = (255 shl 24) or (r shl 16) or (g shl 8) or b
                }
            }
        }

        return result
    }

    override fun onDestroy() {
        super.onDestroy()
        tfliteInterpreter?.close()
    }

    private fun bilateralFilter(
        pixels: IntArray,
        width: Int,
        height: Int,
        radius: Int,
        sigmaColor: Double,
        sigmaSpace: Double
    ): IntArray {
        val result = IntArray(pixels.size)

        for (y in 0 until height) {
            for (x in 0 until width) {
                var sumR = 0.0
                var sumG = 0.0
                var sumB = 0.0
                var sumWeight = 0.0

                val centerPixel = pixels[y * width + x]
                val centerR = (centerPixel shr 16) and 0xFF
                val centerG = (centerPixel shr 8) and 0xFF
                val centerB = centerPixel and 0xFF

                for (ky in -radius..radius) {
                    for (kx in -radius..radius) {
                        val ny = (y + ky).coerceIn(0, height - 1)
                        val nx = (x + kx).coerceIn(0, width - 1)

                        val pixel = pixels[ny * width + nx]
                        val r = (pixel shr 16) and 0xFF
                        val g = (pixel shr 8) and 0xFF
                        val b = pixel and 0xFF

                        val colorDist = sqrt(
                            ((r - centerR) * (r - centerR) +
                                    (g - centerG) * (g - centerG) +
                                    (b - centerB) * (b - centerB)).toDouble()
                        )

                        val spaceDist = sqrt((kx * kx + ky * ky).toDouble())

                        val weight = exp(
                            -(colorDist * colorDist) / (2 * sigmaColor * sigmaColor) -
                                    (spaceDist * spaceDist) / (2 * sigmaSpace * sigmaSpace)
                        )

                        sumR += r * weight
                        sumG += g * weight
                        sumB += b * weight
                        sumWeight += weight
                    }
                }

                if (sumWeight > 0) {
                    val finalR = (sumR / sumWeight).toInt().coerceIn(0, 255)
                    val finalG = (sumG / sumWeight).toInt().coerceIn(0, 255)
                    val finalB = (sumB / sumWeight).toInt().coerceIn(0, 255)
                    result[y * width + x] = (255 shl 24) or (finalR shl 16) or (finalG shl 8) or finalB
                } else {
                    result[y * width + x] = pixels[y * width + x]
                }
            }
        }

        return result
    }

    private fun enhanceColors(pixels: IntArray, saturation: Float, brightness: Float): IntArray {
        val result = IntArray(pixels.size)

        for (i in pixels.indices) {
            val pixel = pixels[i]
            var r = (pixel shr 16) and 0xFF
            var g = (pixel shr 8) and 0xFF
            var b = pixel and 0xFF

            // Convert to HSV
            val hsv = FloatArray(3)
            android.graphics.Color.RGBToHSV(r, g, b, hsv)

            // Increase saturation and brightness
            hsv[1] = (hsv[1] * saturation).coerceIn(0f, 1f)
            hsv[2] = (hsv[2] * brightness).coerceIn(0f, 1f)

            // Convert back to RGB
            val color = android.graphics.Color.HSVToColor(hsv)
            result[i] = color
        }

        return result
    }

    private fun colorQuantization(pixels: IntArray, levels: Int): IntArray {
        val result = IntArray(pixels.size)
        val step = 256 / levels

        for (i in pixels.indices) {
            val pixel = pixels[i]
            val r = (pixel shr 16) and 0xFF
            val g = (pixel shr 8) and 0xFF
            val b = pixel and 0xFF

            val newR = ((r / step) * step + step / 2).coerceIn(0, 255)
            val newG = ((g / step) * step + step / 2).coerceIn(0, 255)
            val newB = ((b / step) * step + step / 2).coerceIn(0, 255)

            result[i] = (255 shl 24) or (newR shl 16) or (newG shl 8) or newB
        }

        return result
    }

    private fun enhanceSkinTones(pixels: IntArray, width: Int, height: Int): IntArray {
        val result = IntArray(pixels.size)
        
        for (i in pixels.indices) {
            val pixel = pixels[i]
            val r = (pixel shr 16) and 0xFF
            val g = (pixel shr 8) and 0xFF
            val b = pixel and 0xFF
            
            // Detect skin tones (simplified heuristic)
            val isSkinTone = r > 95 && g > 40 && b > 20 && 
                            (r - g) > 15 && r > g && r > b &&
                            kotlin.math.abs(r - g) > 15
            
            if (isSkinTone) {
                // Enhance skin tones for anime look
                val newR = (r * 1.1f).toInt().coerceIn(0, 255)
                val newG = (g * 1.05f).toInt().coerceIn(0, 255)
                val newB = (b * 0.95f).toInt().coerceIn(0, 255)
                result[i] = (255 shl 24) or (newR shl 16) or (newG shl 8) or newB
            } else {
                result[i] = pixel
            }
        }
        
        return result
    }

    private fun detectEdges(pixels: IntArray, width: Int, height: Int, threshold: Int): BooleanArray {
        val edges = BooleanArray(pixels.size)

        val sobelX = arrayOf(
            intArrayOf(-1, 0, 1),
            intArrayOf(-2, 0, 2),
            intArrayOf(-1, 0, 1)
        )

        val sobelY = arrayOf(
            intArrayOf(-1, -2, -1),
            intArrayOf(0, 0, 0),
            intArrayOf(1, 2, 1)
        )

        for (y in 1 until height - 1) {
            for (x in 1 until width - 1) {
                var gx = 0
                var gy = 0

                for (ky in -1..1) {
                    for (kx in -1..1) {
                        val pixel = pixels[(y + ky) * width + (x + kx)]
                        val gray = ((pixel shr 16 and 0xFF) + (pixel shr 8 and 0xFF) + (pixel and 0xFF)) / 3

                        gx += gray * sobelX[ky + 1][kx + 1]
                        gy += gray * sobelY[ky + 1][kx + 1]
                    }
                }

                val magnitude = sqrt((gx * gx + gy * gy).toDouble()).toInt()
                edges[y * width + x] = magnitude > threshold
            }
        }

        return edges
    }

    private fun saveGeneratedImage() {
        val bitmap = binding.ivAnime.drawable.toBitmap()

        val filename = "anime_${System.currentTimeMillis()}.jpg"
        val contentValues = android.content.ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, filename)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/AnimeGenerator")
        }

        val uri = contentResolver.insert(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            contentValues
        )

        uri?.let {
            contentResolver.openOutputStream(it)?.use { outputStream ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 95, outputStream)
            }
            Toast.makeText(this, "Image saved to gallery!", Toast.LENGTH_SHORT).show()
        }
    }
}

private fun applyHighQualityAnimePostProcessing(bitmap: Bitmap): Bitmap {
    val w = bitmap.width
    val h = bitmap.height
    val pixels = IntArray(w * h)
    bitmap.getPixels(pixels, 0, w, 0, 0, w, h)

    // Step 1: Advanced bilateral filtering for smooth skin and clean surfaces
    val smoothed = applyAdvancedBilateralFilter(pixels, w, h)
    
    // Step 2: Enhance anime-style colors with proper saturation
    val colorEnhanced = enhanceAnimeStyleColors(smoothed, w, h)
    
    // Step 3: Apply subtle sharpening for crisp edges
    val sharpened = applyAnimeSharpening(colorEnhanced, w, h)
    
    // Step 4: Final color correction for that clean anime look
    val finalPixels = applyFinalAnimeColorCorrection(sharpened, w, h)

    val result = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    result.setPixels(finalPixels, 0, w, 0, 0, w, h)
    return result
}

private fun applyAdvancedBilateralFilter(pixels: IntArray, w: Int, h: Int): IntArray {
    val result = pixels.copyOf()
    val radius = 2
    
    for (y in radius until h - radius) {
        for (x in radius until w - radius) {
            var sumR = 0f; var sumG = 0f; var sumB = 0f; var sumWeight = 0f
            val centerPixel = pixels[y * w + x]
            val centerR = (centerPixel shr 16) and 0xFF
            val centerG = (centerPixel shr 8) and 0xFF
            val centerB = centerPixel and 0xFF
            
            for (dy in -radius..radius) {
                for (dx in -radius..radius) {
                    val neighborPixel = pixels[(y + dy) * w + (x + dx)]
                    val neighborR = (neighborPixel shr 16) and 0xFF
                    val neighborG = (neighborPixel shr 8) and 0xFF
                    val neighborB = neighborPixel and 0xFF
                    
                    // Spatial weight
                    val spatialDist = dx * dx + dy * dy
                    val spatialWeight = exp(-spatialDist / 8.0f)
                    
                    // Color weight
                    val colorDist = (centerR - neighborR) * (centerR - neighborR) +
                                   (centerG - neighborG) * (centerG - neighborG) +
                                   (centerB - neighborB) * (centerB - neighborB)
                    val colorWeight = exp(-colorDist / 1000.0f)
                    
                    val weight = (spatialWeight * colorWeight).toFloat()
                    sumR += neighborR * weight
                    sumG += neighborG * weight
                    sumB += neighborB * weight
                    sumWeight += weight
                }
            }
            
            if (sumWeight > 0) {
                val newR = (sumR / sumWeight).toInt().coerceIn(0, 255)
                val newG = (sumG / sumWeight).toInt().coerceIn(0, 255)
                val newB = (sumB / sumWeight).toInt().coerceIn(0, 255)
                result[y * w + x] = (255 shl 24) or (newR shl 16) or (newG shl 8) or newB
            }
        }
    }
    return result
}

private fun enhanceAnimeStyleColors(pixels: IntArray, w: Int, h: Int): IntArray {
    val result = IntArray(pixels.size)
    
    for (i in pixels.indices) {
        val pixel = pixels[i]
        var r = (pixel shr 16) and 0xFF
        var g = (pixel shr 8) and 0xFF
        var b = pixel and 0xFF
        
        // Convert to HSV for better color manipulation
        val hsv = FloatArray(3)
        android.graphics.Color.RGBToHSV(r, g, b, hsv)
        
        // Enhance saturation for anime-like vibrant colors
        hsv[1] = (hsv[1] * 1.15f).coerceIn(0f, 1f)
        
        // Slightly increase brightness for that clean anime look
        hsv[2] = (hsv[2] * 1.05f).coerceIn(0f, 1f)
        
        // Convert back to RGB
        val enhancedColor = android.graphics.Color.HSVToColor(hsv)
        result[i] = enhancedColor
    }
    return result
}

private fun applyAnimeSharpening(pixels: IntArray, w: Int, h: Int): IntArray {
    val result = pixels.copyOf()
    
    // Unsharp mask for crisp anime edges
    val kernel = arrayOf(
        floatArrayOf(0f, -0.5f, 0f),
        floatArrayOf(-0.5f, 3f, -0.5f),
        floatArrayOf(0f, -0.5f, 0f)
    )
    
    for (y in 1 until h - 1) {
        for (x in 1 until w - 1) {
            var sumR = 0f; var sumG = 0f; var sumB = 0f
            
            for (ky in 0..2) {
                for (kx in 0..2) {
                    val pixel = pixels[(y + ky - 1) * w + (x + kx - 1)]
                    val weight = kernel[ky][kx]
                    sumR += ((pixel shr 16) and 0xFF) * weight
                    sumG += ((pixel shr 8) and 0xFF) * weight
                    sumB += (pixel and 0xFF) * weight
                }
            }
            
            val newR = sumR.toInt().coerceIn(0, 255)
            val newG = sumG.toInt().coerceIn(0, 255)
            val newB = sumB.toInt().coerceIn(0, 255)
            result[y * w + x] = (255 shl 24) or (newR shl 16) or (newG shl 8) or newB
        }
    }
    return result
}

private fun applyFinalAnimeColorCorrection(pixels: IntArray, w: Int, h: Int): IntArray {
    val result = IntArray(pixels.size)
    
    for (i in pixels.indices) {
        val pixel = pixels[i]
        var r = (pixel shr 16) and 0xFF
        var g = (pixel shr 8) and 0xFF
        var b = pixel and 0xFF
        
        // Apply gamma correction for that clean anime look
        r = (255 * pow(r / 255.0, 0.9)).toInt().coerceIn(0, 255)
        g = (255 * pow(g / 255.0, 0.9)).toInt().coerceIn(0, 255)
        b = (255 * pow(b / 255.0, 0.9)).toInt().coerceIn(0, 255)
        
        // Slight color temperature adjustment for warmer anime tones
        r = (r * 1.02f).toInt().coerceIn(0, 255)
        b = (b * 0.98f).toInt().coerceIn(0, 255)
        
        result[i] = (255 shl 24) or (r shl 16) or (g shl 8) or b
    }
    return result
}

private fun applyAnimePostProcessing(bitmap: Bitmap): Bitmap {
    val w = bitmap.width
    val h = bitmap.height
    val px = IntArray(w * h)
    bitmap.getPixels(px, 0, w, 0, 0, w, h)

    // Gentle denoise (3x3 average blended 30% with original)
    val out = px.copyOf()
    for (y in 1 until h - 1) {
        for (x in 1 until w - 1) {
            var sr = 0; var sg = 0; var sb = 0; var c = 0
            for (dy in -1..1) for (dx in -1..1) {
                val p = px[(y + dy) * w + (x + dx)]
                sr += (p shr 16) and 0xFF; sg += (p shr 8) and 0xFF; sb += p and 0xFF; c++
            }
            val ar = sr / c; val ag = sg / c; val ab = sb / c
            val o = px[y * w + x]
            val orr = (o shr 16) and 0xFF; val ogg = (o shr 8) and 0xFF; val obb = o and 0xFF
            val rr = ((ar * 0.3f) + (orr * 0.7f)).toInt()
            val gg = ((ag * 0.3f) + (ogg * 0.7f)).toInt()
            val bb = ((ab * 0.3f) + (obb * 0.7f)).toInt()
            out[y * w + x] = (255 shl 24) or (rr shl 16) or (gg shl 8) or bb
        }
    }

    // Light color boost for anime vibrance
    for (i in out.indices) {
        val p = out[i]; var r = (p shr 16) and 0xFF; var g = (p shr 8) and 0xFF; var b = p and 0xFF
        r = (r * 1.08f).toInt().coerceIn(0, 255)
        g = (g * 1.04f).toInt().coerceIn(0, 255)
        b = (b * 1.12f).toInt().coerceIn(0, 255)
        out[i] = (255 shl 24) or (r shl 16) or (g shl 8) or b
    }

    val result = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    result.setPixels(out, 0, w, 0, 0, w, h)
    return result
}