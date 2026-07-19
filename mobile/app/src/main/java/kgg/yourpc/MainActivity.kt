package kgg.yourpc

import android.content.Context
import android.content.SharedPreferences
import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.util.Log
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.textfield.TextInputLayout
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit

class MainActivity : AppCompatActivity() {
    
    companion object {
        private const val TAG = "MainActivity"
        private const val PREFS_NAME = "nats_config"
        private const val KEY_NATS_URL = "nats_url"
        private const val KEY_CHANNEL = "channel"
    }
    
    private lateinit var etNatsUrl: EditText
    private lateinit var etChannel: EditText
    private lateinit var tvStatus: TextView
    private lateinit var btnConnect: Button
    private lateinit var btnScan: Button
    private lateinit var btnTakePhoto: Button
    private lateinit var btnSelectPhoto: Button
    private lateinit var natsUrlInputLayout: TextInputLayout
    
    private lateinit var prefs: SharedPreferences
    
    // NATS URL显示状态
    private var isNatsUrlVisible = false
    
    private val natsManager = NatsConnectionManager()
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()
    
    private var serverAddress: String? = null
    private var authToken: String? = null
    
    // 本地回环地址标记（IPv6 ::1），需要使用NATS中转传输图片
    private var isLocalhostServer = false
    private var currentChannel = ""
    
    // 权限请求
    private val cameraPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            takePhoto()
        } else {
            Toast.makeText(this, "需要相机权限才能拍照", Toast.LENGTH_SHORT).show()
        }
    }
    
    // 相机拍照（使用TakePicture获取全分辨率图片）
    private var photoUri: Uri? = null
    private val takePhotoLauncher = registerForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { success ->
        if (success) {
            photoUri?.let { uploadImageFromUri(it) }
        }
    }
    
    // 选择照片
    private val selectPhotoLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        uri?.let { uploadImageFromUri(it) }
    }
    
    // 扫码结果
    private val scanLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val scanResult = result.data?.getStringExtra(QrScannerActivity.EXTRA_QR_RESULT)
            if (!scanResult.isNullOrEmpty()) {
                Log.d(TAG, "扫码结果: $scanResult")
                parseAndApplyQRCode(scanResult)
            }
        }
    }
    
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        
        // 初始化SharedPreferences
        prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        
        initViews()
        loadSavedConfig()
        setupListeners()
        setupNatsUrlVisibility()
        
        // 应用启动时自动连接NATS
        connectToNats()
    }
    
    private fun initViews() {
        etNatsUrl = findViewById(R.id.etNatsUrl)
        etChannel = findViewById(R.id.etChannel)
        tvStatus = findViewById(R.id.tvStatus)
        btnConnect = findViewById(R.id.btnConnect)
        btnScan = findViewById(R.id.btnScan)
        btnTakePhoto = findViewById(R.id.btnTakePhoto)
        btnSelectPhoto = findViewById(R.id.btnSelectPhoto)
        natsUrlInputLayout = findViewById(R.id.natsUrlInputLayout)
    }
    
    /**
     * 加载保存的配置
     */
    private fun loadSavedConfig() {
        val savedUrl = prefs.getString(KEY_NATS_URL, "nats://localhost:4222")
        val savedChannel = prefs.getString(KEY_CHANNEL, "PC")
        
        etNatsUrl.setText(savedUrl)
        etChannel.setText(savedChannel)
        
        Log.d(TAG, "加载保存的配置: url=$savedUrl, channel=$savedChannel")
    }
    
    /**
     * 保存配置
     */
    private fun saveConfig(url: String, channel: String) {
        prefs.edit().apply {
            putString(KEY_NATS_URL, url)
            putString(KEY_CHANNEL, channel)
            apply()
        }
        Log.d(TAG, "配置已保存: url=$url, channel=$channel")
    }
    
    private fun setupListeners() {
        // 扫码按钮
        btnScan.setOnClickListener {
            startQRCodeScanner()
        }
        
        // 连接按钮
        btnConnect.setOnClickListener {
            connectToNats()
        }
        
        // 拍照按钮
        btnTakePhoto.setOnClickListener {
            checkCameraPermission()
        }
        
        // 选照片按钮
        btnSelectPhoto.setOnClickListener {
            selectPhotoLauncher.launch("image/*")
        }
    }
    
    /**
     * 设置NATS URL输入框的密码显示切换
     */
    private fun setupNatsUrlVisibility() {
        // 初始状态为隐藏（显示***）
        setNatsUrlVisibility(false)
        
        // 点击输入框时显示原文
        etNatsUrl.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus) {
                // 获得焦点时显示原文
                setNatsUrlVisibility(true)
            } else {
                // 失去焦点时隐藏（显示***）
                setNatsUrlVisibility(false)
            }
        }
        
        // 点击末尾图标也可以切换显示/隐藏
        natsUrlInputLayout.setEndIconOnClickListener {
            isNatsUrlVisible = !isNatsUrlVisible
            setNatsUrlVisibility(isNatsUrlVisible)
        }
    }
    
    /**
     * 设置NATS URL的显示/隐藏
     */
    private fun setNatsUrlVisibility(visible: Boolean) {
        isNatsUrlVisible = visible
        if (visible) {
            // 显示原文
            etNatsUrl.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
            etNatsUrl.transformationMethod = null
            natsUrlInputLayout.endIconMode = com.google.android.material.textfield.TextInputLayout.END_ICON_PASSWORD_TOGGLE
        } else {
            // 隐藏为***
            etNatsUrl.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            etNatsUrl.transformationMethod = android.text.method.PasswordTransformationMethod.getInstance()
            natsUrlInputLayout.endIconMode = com.google.android.material.textfield.TextInputLayout.END_ICON_CUSTOM
            natsUrlInputLayout.endIconDrawable = ResourcesCompat.getDrawable(
                resources, 
                android.R.drawable.ic_menu_view, 
                theme
            )
        }
        // 保持光标在末尾
        etNatsUrl.setSelection(etNatsUrl.text?.length ?: 0)
    }
    
    private fun connectToNats() {
        val url = etNatsUrl.text.toString().trim()
        val channel = etChannel.text.toString().trim()
        currentChannel = channel
        
        Log.d(TAG, "开始连接NATS: url=$url, channel=$channel")
        
        if (url.isEmpty() || channel.isEmpty()) {
            Log.e(TAG, "NATS配置不完整")
            updateStatus("请填写完整的NATS配置", false)
            setButtonsEnabled(false)
            return
        }
        
        updateStatus("正在连接NATS...", false)
        setButtonsEnabled(false)
        btnConnect.isEnabled = false
        
        lifecycleScope.launch {
            val result = natsManager.connect(url, channel)
            
            result.fold(
                onSuccess = { 
                    Log.d(TAG, "NATS连接成功")
                    // 连接成功后保存配置
                    saveConfig(url, channel)
                    updateStatus("NATS连接成功，正在获取服务器地址...", true)
                    btnConnect.text = "重连"
                    btnConnect.isEnabled = true
                    subscribeToChannel(channel)
                    requestServerAddress(channel)
                },
                onFailure = { e ->
                    Log.e(TAG, "NATS连接失败: ${e.message}", e)
                    updateStatus("NATS连接失败: ${e.message}", false)
                    setButtonsEnabled(false)
                    btnConnect.isEnabled = true
                    Toast.makeText(this@MainActivity, "连接NATS失败", Toast.LENGTH_SHORT).show()
                }
            )
        }
    }
    
    private fun subscribeToChannel(channel: String) {
        lifecycleScope.launch {
            natsManager.subscribe(channel) { message ->
                runOnUiThread {
                    updateStatus("收到消息: $message", true)
                }
            }
        }
    }
    
    private fun requestServerAddress(channel: String) {
        Log.d(TAG, "请求服务器地址...")
        lifecycleScope.launch {
            val result = natsManager.request(channel, "get_address")
            
            result.fold(
                onSuccess = { responseJson ->
                    Log.d(TAG, "获取到NATS响应: $responseJson")
                    if (responseJson.isNotEmpty()) {
                        try {
                            // 解析JSON响应
                            val json = JSONObject(responseJson)
                            serverAddress = json.optString("address", "")
                            authToken = json.optString("token", "")
                            
                            Log.d(TAG, "服务器地址: $serverAddress")
                            Log.d(TAG, "认证Token: $authToken")
                            
                            if (serverAddress!!.isNotEmpty()) {
                                isLocalhostServer = isLocalhostAddress(serverAddress!!)
                                if (isLocalhostServer) {
                                    Log.d(TAG, "检测到本地回环地址(::1)，图片将通过NATS传输")
                                    updateStatus("本地回环(::1)，图片将通过NATS传输", true)
                                } else {
                                    updateStatus("已连接到服务器: $serverAddress", true)
                                }
                                setButtonsEnabled(true)
                            } else {
                                Log.e(TAG, "服务器地址为空")
                                serverAddress = null
                                authToken = null
                                isLocalhostServer = false
                                updateStatus("未获取到服务器地址", false)
                                setButtonsEnabled(false)
                            }
                        } catch (e: Exception) {
                            Log.e(TAG, "解析NATS响应失败", e)
                            serverAddress = null
                            authToken = null
                            isLocalhostServer = false
                            updateStatus("解析响应失败: ${e.message}", false)
                            setButtonsEnabled(false)
                        }
                    } else {
                        Log.e(TAG, "NATS响应为空")
                        serverAddress = null
                        authToken = null
                        isLocalhostServer = false
                        updateStatus("未获取到服务器地址", false)
                        setButtonsEnabled(false)
                    }
                },
                onFailure = { e ->
                    Log.e(TAG, "获取服务器地址失败: ${e.message}", e)
                    serverAddress = null
                    authToken = null
                    isLocalhostServer = false
                    updateStatus("获取服务器地址失败: ${e.message}", false)
                    setButtonsEnabled(false)
                    Toast.makeText(this@MainActivity, "未获取到服务器地址", Toast.LENGTH_SHORT).show()
                }
            )
        }
    }
    
    /**
     * 启动二维码扫描
     */
    private fun startQRCodeScanner() {
        val intent = Intent(this, QrScannerActivity::class.java)
        scanLauncher.launch(intent)
    }
    
    /**
     * 解析并应用二维码配置
     */
    private fun parseAndApplyQRCode(qrContent: String) {
        try {
            // 解析JSON
            val json = JSONObject(qrContent)
            val address = json.optString("address", "")
            val token = json.optString("token", "")
            
            if (address.isEmpty()) {
                Toast.makeText(this, "二维码格式错误：缺少address字段", Toast.LENGTH_LONG).show()
                return
            }
            
            // 提取NATS URL（二维码中可能不包含，需要用户手动配置）
            // 这里我们只设置服务器地址和token
            serverAddress = address
            authToken = token
            isLocalhostServer = isLocalhostAddress(address)
            
            Log.d(TAG, "从二维码解析 - 地址: $address, Token: $token")
            
            // 如果地址是本地回环(::1)，必须要有NATS中转
            if (isLocalhostServer && !natsManager.isConnected) {
                Log.e(TAG, "本地回环地址需要NATS中转，但NATS未连接")
                updateStatus("本地回环(::1)需要NATS中转，请先连接NATS", false)
                setButtonsEnabled(false)
                Toast.makeText(this, "::1地址需要NATS中转服务器，请先连接", Toast.LENGTH_LONG).show()
            } else {
                val statusMsg = if (isLocalhostServer) "已扫码配置(::1)，图片将通过NATS传输" else "已扫码配置: $address"
                updateStatus(statusMsg, true)
                setButtonsEnabled(true)
                Toast.makeText(this, "配置已应用，可以开始使用", Toast.LENGTH_LONG).show()
            }
            
        } catch (e: Exception) {
            Log.e(TAG, "解析二维码失败", e)
            Toast.makeText(this, "二维码格式错误: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }
    
    private fun checkCameraPermission() {
        when {
            ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == 
                    PackageManager.PERMISSION_GRANTED -> {
                takePhoto()
            }
            ActivityCompat.shouldShowRequestPermissionRationale(this, 
                    Manifest.permission.CAMERA) -> {
                Toast.makeText(this, "需要相机权限才能拍照", Toast.LENGTH_SHORT).show()
                cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
            }
            else -> {
                cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
            }
        }
    }
    
    private fun takePhoto() {
        // 创建临时文件用于保存全分辨率照片
        val photoFile = java.io.File.createTempFile("photo_", ".jpg", cacheDir)
        photoUri = androidx.core.content.FileProvider.getUriForFile(
            this,
            "${packageName}.fileprovider",
            photoFile
        )
        takePhotoLauncher.launch(photoUri)
    }
    
    private fun uploadImage(bitmap: Bitmap) {
        if (serverAddress.isNullOrEmpty()) {
            Log.e(TAG, "服务器地址不可用")
            Toast.makeText(this, "服务器地址不可用", Toast.LENGTH_SHORT).show()
            return
        }
        
        Log.d(TAG, "开始上传图片, 服务器地址: $serverAddress")
        
        // 如果是本地回环地址(::1)，通过NATS传输图片
        if (isLocalhostServer) {
            if (!natsManager.isConnected) {
                Log.e(TAG, "NATS未连接，无法通过::1传输图片")
                updateStatus("NATS未连接，请先连接NATS中转服务器", false)
                Toast.makeText(this, "NATS未连接，无法通过::1传输图片", Toast.LENGTH_LONG).show()
                return
            }
            Log.d(TAG, "使用NATS通道传输图片(::1回环)")
            updateStatus("正在通过NATS传输图片...", true)
            setButtonsEnabled(false)
            val byteArrayOutputStream = ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.JPEG, 90, byteArrayOutputStream)
            val imageBytes = byteArrayOutputStream.toByteArray()
            Log.d(TAG, "图片压缩后大小: ${imageBytes.size} bytes")
            uploadImageBytesViaNats(imageBytes)
            return
        }
        
        updateStatus("正在上传图片...", true)
        setButtonsEnabled(false)
        
        lifecycleScope.launch {
            try {
                // 在IO线程执行网络请求
                val result = withContext(Dispatchers.IO) {
                    val byteArrayOutputStream = ByteArrayOutputStream()
                    bitmap.compress(Bitmap.CompressFormat.JPEG, 90, byteArrayOutputStream)
                    val imageBytes = byteArrayOutputStream.toByteArray()
                    Log.d(TAG, "图片压缩后大小: ${imageBytes.size} bytes")
                    
                    val requestBody = MultipartBody.Builder()
                        .setType(MultipartBody.FORM)
                        .addFormDataPart(
                            "file",
                            "photo.jpg",
                            imageBytes.toRequestBody("image/jpeg".toMediaType())
                        )
                        .build()
                    
                    val url = "${serverAddress!!.trimEnd('/')}/image"
                    Log.d(TAG, "上传URL: $url")
                    
                    val requestBuilder = Request.Builder()
                        .url(url)
                        .put(requestBody)
                    
                    // 添加Authorization头
                    if (!authToken.isNullOrEmpty()) {
                        requestBuilder.header("Authorization", authToken!!)
                        Log.d(TAG, "添加Authorization头")
                    }
                    
                    val request = requestBuilder.build()
                    
                    Log.d(TAG, "发送HTTP请求...")
                    httpClient.newCall(request).execute().use { response ->
                        val responseCode = response.code
                        val responseBody = response.body?.string() ?: ""
                        
                        Log.d(TAG, "HTTP响应码: $responseCode")
                        Log.d(TAG, "HTTP响应体: $responseBody")
                        Log.d(TAG, "响应是否成功: ${response.isSuccessful}")
                        
                        // 返回响应结果
                        response.isSuccessful to responseBody
                    }
                }
                
                // 回到主线程更新UI
                val (isSuccess, responseBody) = result
                runOnUiThread {
                    if (isSuccess) {
                        try {
                            val json = JSONObject(responseBody)
                            val message = json.optString("message", "成功")
                            Log.d(TAG, "上传成功: $message")
                            updateStatus(message, true)
                            Toast.makeText(this@MainActivity, message, Toast.LENGTH_LONG).show()
                        } catch (e: Exception) {
                            Log.e(TAG, "解析成功响应失败", e)
                            updateStatus("上传成功: $responseBody", true)
                            Toast.makeText(this@MainActivity, "上传成功", Toast.LENGTH_LONG).show()
                        }
                    } else {
                        try {
                            val json = JSONObject(responseBody)
                            val message = json.optString("message", "上传失败")
                            Log.e(TAG, "上传失败(服务器返回): $message")
                            updateStatus(message, false)
                            Toast.makeText(this@MainActivity, message, Toast.LENGTH_LONG).show()
                        } catch (e: Exception) {
                            Log.e(TAG, "解析错误响应失败: $responseBody", e)
                            updateStatus("上传失败: $responseBody", false)
                            Toast.makeText(this@MainActivity, "上传失败", Toast.LENGTH_LONG).show()
                        }
                    }
                    setButtonsEnabled(true)
                }
            } catch (e: Exception) {
                Log.e(TAG, "上传异常", e)
                runOnUiThread {
                    updateStatus("上传失败: ${e.message}", false)
                    Toast.makeText(this@MainActivity, "上传失败: ${e.message}", Toast.LENGTH_LONG).show()
                    setButtonsEnabled(true)
                }
            }
        }
    }
    
    private fun uploadImageFromUri(uri: Uri) {
        if (serverAddress.isNullOrEmpty()) {
            Log.e(TAG, "服务器地址不可用")
            Toast.makeText(this, "服务器地址不可用", Toast.LENGTH_SHORT).show()
            return
        }
        
        Log.d(TAG, "开始从URI上传图片: $uri")
        
        // 如果是本地回环地址(::1)，通过NATS传输图片
        if (isLocalhostServer) {
            if (!natsManager.isConnected) {
                Log.e(TAG, "NATS未连接，无法通过::1传输图片")
                updateStatus("NATS未连接，请先连接NATS中转服务器", false)
                Toast.makeText(this, "NATS未连接，无法通过::1传输图片", Toast.LENGTH_LONG).show()
                return
            }
            Log.d(TAG, "使用NATS通道传输图片(::1回环)")
            updateStatus("正在通过NATS传输图片...", true)
            setButtonsEnabled(false)
            lifecycleScope.launch {
                try {
                    val imageBytes = withContext(Dispatchers.IO) {
                        val inputStream = contentResolver.openInputStream(uri)
                        val bytes = inputStream?.readBytes() ?: byteArrayOf()
                        inputStream?.close()
                        bytes
                    }
                    if (imageBytes.isEmpty()) {
                        runOnUiThread {
                            Log.e(TAG, "读取图片失败，字节为空")
                            updateStatus("读取图片失败", false)
                            Toast.makeText(this@MainActivity, "读取图片失败", Toast.LENGTH_SHORT).show()
                            setButtonsEnabled(true)
                        }
                        return@launch
                    }
                    Log.d(TAG, "图片文件大小: ${imageBytes.size} bytes")
                    uploadImageBytesViaNats(imageBytes)
                } catch (e: Exception) {
                    Log.e(TAG, "读取图片异常", e)
                    runOnUiThread {
                        updateStatus("读取图片失败: ${e.message}", false)
                        setButtonsEnabled(true)
                    }
                }
            }
            return
        }
        
        updateStatus("正在上传图片...", true)
        setButtonsEnabled(false)
        
        lifecycleScope.launch {
            try {
                // 在IO线程执行网络请求
                val result = withContext(Dispatchers.IO) {
                    val inputStream = contentResolver.openInputStream(uri)
                    val bytes = inputStream?.readBytes() ?: byteArrayOf()
                    inputStream?.close()
                    Log.d(TAG, "图片文件大小: ${bytes.size} bytes")
                    
                    val fileName = getFileName(uri) ?: "image.jpg"
                    Log.d(TAG, "文件名: $fileName")
                    
                    val requestBody = MultipartBody.Builder()
                        .setType(MultipartBody.FORM)
                        .addFormDataPart(
                            "file",
                            fileName,
                            bytes.toRequestBody("image/jpeg".toMediaType())
                        )
                        .build()
                    
                    val url = "${serverAddress!!.trimEnd('/')}/image"
                    Log.d(TAG, "上传URL: $url")
                    
                    val requestBuilder = Request.Builder()
                        .url(url)
                        .put(requestBody)
                    
                    // 添加Authorization头
                    if (!authToken.isNullOrEmpty()) {
                        requestBuilder.header("Authorization", authToken!!)
                        Log.d(TAG, "添加Authorization头")
                    }
                    
                    val request = requestBuilder.build()
                    
                    Log.d(TAG, "发送HTTP请求...")
                    httpClient.newCall(request).execute().use { response ->
                        val responseCode = response.code
                        val responseBody = response.body?.string() ?: ""
                        
                        Log.d(TAG, "HTTP响应码: $responseCode")
                        Log.d(TAG, "HTTP响应体: $responseBody")
                        Log.d(TAG, "响应是否成功: ${response.isSuccessful}")
                        
                        // 返回响应结果
                        response.isSuccessful to responseBody
                    }
                }
                
                // 回到主线程更新UI
                val (isSuccess, responseBody) = result
                runOnUiThread {
                    if (isSuccess) {
                        try {
                            val json = JSONObject(responseBody)
                            val message = json.optString("message", "成功")
                            Log.d(TAG, "上传成功: $message")
                            updateStatus(message, true)
                            Toast.makeText(this@MainActivity, message, Toast.LENGTH_LONG).show()
                        } catch (e: Exception) {
                            Log.e(TAG, "解析成功响应失败", e)
                            updateStatus("上传成功: $responseBody", true)
                            Toast.makeText(this@MainActivity, "上传成功", Toast.LENGTH_LONG).show()
                        }
                    } else {
                        try {
                            val json = JSONObject(responseBody)
                            val message = json.optString("message", "上传失败")
                            Log.e(TAG, "上传失败(服务器返回): $message")
                            updateStatus(message, false)
                            Toast.makeText(this@MainActivity, message, Toast.LENGTH_LONG).show()
                        } catch (e: Exception) {
                            Log.e(TAG, "解析错误响应失败: $responseBody", e)
                            updateStatus("上传失败: $responseBody", false)
                            Toast.makeText(this@MainActivity, "上传失败", Toast.LENGTH_LONG).show()
                        }
                    }
                    setButtonsEnabled(true)
                }
            } catch (e: Exception) {
                Log.e(TAG, "上传异常", e)
                runOnUiThread {
                    updateStatus("上传失败: ${e.message}", false)
                    Toast.makeText(this@MainActivity, "上传失败: ${e.message}", Toast.LENGTH_LONG).show()
                    setButtonsEnabled(true)
                }
            }
        }
    }
    
    private fun getFileName(uri: Uri): String? {
        var result: String? = null
        val cursor = contentResolver.query(uri, null, null, null, null)
        cursor?.use {
            if (it.moveToFirst()) {
                val displayNameIndex = it.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (displayNameIndex != -1) {
                    result = it.getString(displayNameIndex)
                }
            }
        }
        return result
    }
    
    private fun updateStatus(message: String, success: Boolean) {
        tvStatus.text = "状态：$message"
        tvStatus.setTextColor(if (success) 0xFF4CAF50.toInt() else 0xFFF44336.toInt())
    }
    
    /**
     * 检查地址是否为IPv6本地回环地址 ::1
     */
    private fun isLocalhostAddress(address: String): Boolean {
        return address.contains("[::1]")
    }
    
    /**
     * 通过NATS传输图片数据
     * 协议：发送 b"image" + 图片数据，服务端解析并返回JSON结果
     */
    private fun uploadImageBytesViaNats(imageBytes: ByteArray) {
        val channel = currentChannel
        if (channel.isEmpty()) {
            Log.e(TAG, "NATS频道为空")
            updateStatus("NATS频道未配置", false)
            setButtonsEnabled(true)
            return
        }
        
        lifecycleScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    // 拼接 b"image" + 图片数据
                    val imagePrefix = "image".toByteArray(Charsets.UTF_8)
                    val combinedData = imagePrefix + imageBytes
                    Log.d(TAG, "通过NATS发送图片, 数据大小: ${combinedData.size} bytes")
                    
                    natsManager.requestBinary(channel, combinedData)
                }
                
                result.fold(
                    onSuccess = { responseJson ->
                        Log.d(TAG, "NATS图片传输响应: $responseJson")
                        try {
                            val json = JSONObject(responseJson)
                            val message = json.optString("message", "成功")
                            val status = json.optString("status", "success")
                            updateStatus(message, status == "success")
                            Toast.makeText(this@MainActivity, message, Toast.LENGTH_LONG).show()
                        } catch (e: Exception) {
                            Log.e(TAG, "解析NATS图片响应失败", e)
                            updateStatus("传输成功: $responseJson", true)
                            Toast.makeText(this@MainActivity, "图片传输成功", Toast.LENGTH_LONG).show()
                        }
                        setButtonsEnabled(true)
                    },
                    onFailure = { e ->
                        Log.e(TAG, "NATS图片传输失败: ${e.message}", e)
                        updateStatus("NATS传输失败: ${e.message}", false)
                        Toast.makeText(this@MainActivity, "图片传输失败: ${e.message}", Toast.LENGTH_LONG).show()
                        setButtonsEnabled(true)
                    }
                )
            } catch (e: Exception) {
                Log.e(TAG, "NATS图片传输异常", e)
                runOnUiThread {
                    updateStatus("传输失败: ${e.message}", false)
                    Toast.makeText(this@MainActivity, "传输失败: ${e.message}", Toast.LENGTH_LONG).show()
                    setButtonsEnabled(true)
                }
            }
        }
    }
    
    private fun setButtonsEnabled(enabled: Boolean) {
        btnTakePhoto.isEnabled = enabled
        btnSelectPhoto.isEnabled = enabled
    }
    
    override fun onDestroy() {
        super.onDestroy()
        natsManager.disconnect()
    }
}
