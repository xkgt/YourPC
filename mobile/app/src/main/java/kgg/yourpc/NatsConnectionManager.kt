package kgg.yourpc

import io.nats.client.Connection
import io.nats.client.Message
import io.nats.client.Nats
import io.nats.client.Subscription
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class NatsConnectionManager {
    
    private var connection: Connection? = null
    private var subscription: Subscription? = null
    var isConnected = false
        private set
    
    /**
     * 连接到NATS服务器
     */
    suspend fun connect(url: String, channel: String): Result<String> = withContext(Dispatchers.IO) {
        try {
            // 如果已有连接，先关闭
            disconnect()
            
            val options = io.nats.client.Options.Builder()
                .server(url)
                .build()
            
            connection = Nats.connect(options)
            isConnected = true
            Result.success(channel)
        } catch (e: Exception) {
            isConnected = false
            Result.failure(e)
        }
    }
    
    /**
     * 发送消息并等待响应
     */
    suspend fun request(subject: String, message: String): Result<String> = withContext(Dispatchers.IO) {
        try {
            if (connection == null || !isConnected) {
                return@withContext Result.failure(IllegalStateException("NATS未连接"))
            }
            
            val future = connection!!.request(subject, message.toByteArray(Charsets.UTF_8))
            val response: Message = future.get() // 等待响应
            val responseStr = String(response.getData(), Charsets.UTF_8)
            Result.success(responseStr)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
    
    /**
     * 发送二进制数据并等待响应（用于图片等二进制传输）
     */
    suspend fun requestBinary(subject: String, data: ByteArray): Result<String> = withContext(Dispatchers.IO) {
        try {
            if (connection == null || !isConnected) {
                return@withContext Result.failure(IllegalStateException("NATS未连接"))
            }
            
            val future = connection!!.request(subject, data)
            val response: Message = future.get()
            val responseStr = String(response.getData(), Charsets.UTF_8)
            Result.success(responseStr)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
    
    /**
     * 订阅频道消息
     */
    suspend fun subscribe(channel: String, callback: (String) -> Unit): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            if (connection == null || !isConnected) {
                return@withContext Result.failure(IllegalStateException("NATS未连接"))
            }
            
            subscription = connection!!.subscribe(channel)
            
            // 在后台线程监听消息
            Thread {
                try {
                    while (!Thread.interrupted() && subscription?.isActive == true) {
                        val msg = subscription?.nextMessage(1000)
                        if (msg != null) {
                            val message = String(msg.getData(), Charsets.UTF_8)
                            callback(message)
                        }
                    }
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }.apply {
                isDaemon = true
                start()
            }
            
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
    
    /**
     * 断开连接
     */
    fun disconnect() {
        try {
            subscription?.unsubscribe()
            subscription = null
        } catch (e: Exception) {
            e.printStackTrace()
        }
        
        try {
            connection?.close()
        } catch (e: Exception) {
            e.printStackTrace()
        } finally {
            connection = null
            isConnected = false
        }
    }
}
