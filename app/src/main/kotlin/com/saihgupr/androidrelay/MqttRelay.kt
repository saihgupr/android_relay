package com.saihgupr.androidrelay

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import org.eclipse.paho.client.mqttv3.*
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence

data class MqttConfig(
    val brokerIp: String,
    val topic: String,
    val useAuth: Boolean,
    val username: String,
    val password: String
) {
    companion object {
        fun fromPrefs(prefs: SharedPreferences): MqttConfig = MqttConfig(
            brokerIp = prefs.getString("broker_ip", "192.168.1.199") ?: "192.168.1.199",
            topic = prefs.getString("topic", "android_tv/playback_state") ?: "android_tv/playback_state",
            useAuth = prefs.getBoolean("use_auth", false),
            username = prefs.getString("username", "") ?: "",
            password = prefs.getString("password", "") ?: ""
        )
    }
}

class MqttRelay(
    context: Context,
    private val config: MqttConfig = MqttConfig.fromPrefs(
        context.getSharedPreferences("mqtt_config", Context.MODE_PRIVATE)
    )
) {
    private val serverUri: String
        get() = "tcp://${config.brokerIp}:1883"

    private val defaultTopic: String
        get() = config.topic

    private val clientId = "AndroidTVRelay_${android.os.Build.ID}_${java.util.UUID.randomUUID().toString().take(4)}"
    private var mqttClient: MqttClient? = null

    interface MqttStatusListener {
        fun onStatusUpdate(message: String, isError: Boolean = false)
    }

    fun connect(listener: MqttStatusListener? = null) {
        try {
            Thread {
                try {
                    val uri = serverUri
                    val cid = clientId
                    Log.i("AndroidRelay", "Configuring MQTT client for $uri with ID $cid")
                    mqttClient = MqttClient(uri, cid, MemoryPersistence())
                    val options = MqttConnectOptions()
                    options.isAutomaticReconnect = true
                    options.isCleanSession = true
                    options.connectionTimeout = 10

                    if (config.useAuth) {
                        options.userName = config.username
                        options.password = config.password.toCharArray()
                    }

                    mqttClient?.setCallback(object : MqttCallbackExtended {
                        override fun connectComplete(reconnect: Boolean, serverURI: String?) {
                            Log.i("AndroidRelay", "Connect successful to $serverURI (reconnect: $reconnect)")
                            listener?.onStatusUpdate("Connected to $serverURI")
                        }
                        override fun connectionLost(cause: Throwable?) {
                            Log.w("AndroidRelay", "Connection lost: ${cause?.message}")
                            listener?.onStatusUpdate("Connection lost: ${cause?.message}", true)
                        }
                        override fun messageArrived(topic: String?, message: MqttMessage?) {}
                        override fun deliveryComplete(token: IMqttDeliveryToken?) {}
                    })

                    Log.i("AndroidRelay", "Attempting to connect to $uri...")
                    listener?.onStatusUpdate("Connecting to $uri...")
                    mqttClient?.connect(options)
                } catch (e: MqttException) {
                    Log.e("AndroidRelay", "MqttException during connect: ${e.message}", e)
                    listener?.onStatusUpdate("MQTT Error: ${e.message}", true)
                } catch (e: Exception) {
                    Log.e("AndroidRelay", "Unexpected error during connect: ${e.message}", e)
                    listener?.onStatusUpdate("Error: ${e.message}", true)
                }
            }.start()
        } catch (e: Exception) {
            Log.e("AndroidRelay", "Error spawning connect thread", e)
            listener?.onStatusUpdate("Failed to start connection thread", true)
        }
    }

    fun publish(topic: String? = null, payload: String) {
        try {
            val client = mqttClient
            if (client != null && client.isConnected) {
                val targetTopic = topic ?: defaultTopic
                Log.d("AndroidRelay", "Publishing to $targetTopic: $payload")
                val message = MqttMessage(payload.toByteArray())
                message.qos = 1
                client.publish(targetTopic, message)
            } else {
                Log.w("AndroidRelay", "Cannot publish: Client not connected")
            }
        } catch (e: Exception) {
            Log.e("AndroidRelay", "Error publishing", e)
        }
    }

    fun disconnect() {
        try {
            mqttClient?.disconnect()
        } catch (e: Exception) {
            Log.e("AndroidRelay", "Error disconnecting", e)
        }
    }
}
