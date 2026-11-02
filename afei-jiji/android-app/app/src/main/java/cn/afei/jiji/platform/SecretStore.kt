package cn.afei.jiji.platform

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import android.util.Base64
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton

fun normalizeApiBase(value: String): String {
    val url = value.trim().trimEnd('/').toHttpUrl()
    require(url.scheme == "https" && url.username.isEmpty() && url.password.isEmpty() && url.query == null && url.fragment == null) { "请填写 HTTPS 服务地址，地址中不要携带密钥或查询参数" }
    require(!url.encodedPath.endsWith("/chat/completions")) { "请填写服务根地址，可包含 /v1，不包含 /chat/completions" }
    return url.toString().trimEnd('/')
}

@Serializable private data class BoundSecret(val address: String, val iv: String, val ciphertext: String)
interface ApiKeyStore { fun read(address: String): String? }
interface ApiSecretStore : ApiKeyStore {
    fun save(address: String, value: String)
    fun clear()
    fun configured(address: String): Boolean
}
fun usesDeepSeekProtocol(base: String): Boolean = base.toHttpUrl().host == "api.deepseek.com"
@Singleton
class SecretStore @Inject constructor(@ApplicationContext context: Context, private val json: Json) : ApiSecretStore {
    private val file = AtomicFile(File(context.noBackupFilesDir, "provider-key.json"))
    private val alias = "afei-jiji-api-key-v1"
    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }
    @Synchronized override fun save(address: String, value: String) {
        require(value.isNotBlank() && value.length <= 8192) { "请填写有效密钥" }
        val base = normalizeApiBase(address)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()); updateAAD(base.toByteArray()) }
        val data = BoundSecret(base, Base64.encodeToString(cipher.iv, Base64.NO_WRAP), Base64.encodeToString(cipher.doFinal(value.trim().toByteArray()), Base64.NO_WRAP))
        val output = file.startWrite()
        try { output.write(json.encodeToString(BoundSecret.serializer(), data).toByteArray()); file.finishWrite(output) } catch (e: Throwable) { file.failWrite(output); throw e }
    }
    @Synchronized override fun read(address: String): String? = runCatching {
        val base = normalizeApiBase(address)
        val data = file.openRead().use { json.decodeFromString<BoundSecret>(it.readBytes().decodeToString()) }
        if (data.address != base) return null
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, Base64.decode(data.iv, Base64.NO_WRAP))); updateAAD(base.toByteArray()) }
        cipher.doFinal(Base64.decode(data.ciphertext, Base64.NO_WRAP)).decodeToString()
    }.getOrNull()
    override fun configured(address: String): Boolean = !read(address).isNullOrBlank()
    @Synchronized override fun clear() { file.delete() }
}

