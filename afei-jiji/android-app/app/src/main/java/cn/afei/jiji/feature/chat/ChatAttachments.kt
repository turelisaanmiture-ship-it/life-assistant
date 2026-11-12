package cn.afei.jiji.feature.chat

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import cn.afei.jiji.app.*
import cn.afei.jiji.data.local.ChatImage
import com.mikepenz.markdown.model.rememberMarkdownState
import com.mikepenz.markdown.model.rememberStreamingMarkdownState
import com.mikepenz.markdown.m3.Markdown
import com.mikepenz.markdown.m3.markdownColor
import com.mikepenz.markdown.m3.markdownTypography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Base64

@Composable
fun AssistantBody(text: String, modifier: Modifier = Modifier, streaming: Boolean = false) {
    val content = remember(text) { cn.afei.jiji.ai.AssistantMarkdown.forDisplay(text) }
    val style = TextStyle(color = Ink, fontSize = 16.sp, lineHeight = 25.sp)
    val colors = markdownColor(text = Ink)
    val typography = markdownTypography(text = style, paragraph = style, ordered = style, bullet = style, list = style, quote = style,
        h1 = style.copy(fontSize = 20.sp, fontWeight = FontWeight.Bold), h2 = style.copy(fontSize = 19.sp, fontWeight = FontWeight.Bold),
        h3 = style.copy(fontSize = 18.sp, fontWeight = FontWeight.Bold), h4 = style.copy(fontWeight = FontWeight.Bold), h5 = style.copy(fontWeight = FontWeight.Bold), h6 = style.copy(fontWeight = FontWeight.Bold))
    if (streaming) {
        var revision by remember { mutableIntStateOf(0) }
        val state = key(revision) { rememberStreamingMarkdownState() }
        LaunchedEffect(state, content) {
            val previous = state.content.toString()
            if (content.startsWith(previous)) state.append(content.substring(previous.length)) else revision++
        }
        Markdown(streamingMarkdownState = state, modifier = modifier, colors = colors, typography = typography)
    } else {
        Markdown(markdownState = rememberMarkdownState(content), modifier = modifier, colors = colors, typography = typography)
    }
}

@Composable
fun ChatImageStrip(images: List<ChatImage>, remove: ((String) -> Unit)? = null, compact: Boolean = false) {
    var selected by remember { mutableStateOf<ChatImage?>(null) }
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        images.forEachIndexed { index, image ->
            Row(verticalAlignment = Alignment.Top) {
                ImagePreview(image, Modifier.size(if (compact) 56.dp else 90.dp).clip(RoundedCornerShape(10.dp)).clickable { selected = image }, "聊天图片${index + 1}")
                if (remove != null) IconButton(onClick = { remove(image.id) }, modifier = Modifier.size(48.dp).semantics { contentDescription = "移除图片${index + 1}" }) {
                    Box(Modifier.size(24.dp).background(Paper, RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) { ReiconIcon("close", Modifier.size(16.dp)) }
                }
            }
        }
    }
    selected?.let { image -> Dialog(onDismissRequest = { selected = null }) {
        Surface(Modifier.fillMaxWidth().fillMaxHeight(.85f), shape = RoundedCornerShape(20.dp), color = Paper) { Column(Modifier.fillMaxSize().padding(12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("图片预览", Modifier.weight(1f))
                TextButton(onClick = { selected = null }) { Text("关闭") }
            }
            ImagePreview(image, Modifier.fillMaxWidth().weight(1f), "图片预览", maxDimension = 2048)
        } }
    } }
}

@Composable
private fun ImagePreview(image: ChatImage, modifier: Modifier, description: String, maxDimension: Int = 512) {
    val bitmap by produceState<Bitmap?>(null, image.id, image.base64, maxDimension) {
        value = withContext(Dispatchers.Default) {
            runCatching {
                val data = Base64.getDecoder().decode(image.base64)
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(data, 0, data.size, bounds)
                var sample = 1
                while (bounds.outWidth / sample > maxDimension || bounds.outHeight / sample > maxDimension) sample *= 2
                BitmapFactory.decodeByteArray(data, 0, data.size, BitmapFactory.Options().apply { inSampleSize = sample })
            }.getOrNull()
        }
    }
    val value = bitmap
    if (value != null) Image(value.asImageBitmap(), description, modifier, contentScale = ContentScale.Fit)
    else Box(modifier.background(Soft), contentAlignment = Alignment.Center) { Text("图片", color = Muted) }
}
