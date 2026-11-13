package cn.afei.jiji.app

import androidx.annotation.DrawableRes
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import cn.afei.jiji.R

/** Canonical Reicon Outline geometry exported to Android vector resources. */
@DrawableRes internal fun reiconResource(name: String): Int = when (name) {
    "wallet" -> R.drawable.reicon_wallet
    "ledger" -> R.drawable.reicon_ledger
    "plan" -> R.drawable.reicon_plan
    "ai" -> R.drawable.reicon_ai
    "health" -> R.drawable.reicon_health
    "weight" -> R.drawable.reicon_weight
    "me" -> R.drawable.reicon_me
    "plus" -> R.drawable.reicon_plus
    "more" -> R.drawable.reicon_more
    "close" -> R.drawable.reicon_close
    "back" -> R.drawable.reicon_back
    "next" -> R.drawable.reicon_next
    "down" -> R.drawable.reicon_down
    "send" -> R.drawable.reicon_send
    "keyboard" -> R.drawable.reicon_keyboard
    "voice" -> R.drawable.reicon_voice
    "mic" -> R.drawable.reicon_mic
    "image" -> R.drawable.reicon_image
    "camera" -> R.drawable.reicon_camera
    "note" -> R.drawable.reicon_note
    "backup" -> R.drawable.reicon_backup
    "key" -> R.drawable.reicon_key
    "bell" -> R.drawable.reicon_bell
    "search" -> R.drawable.reicon_search
    "food" -> R.drawable.reicon_food
    "water" -> R.drawable.reicon_water
    "transport" -> R.drawable.reicon_transport
    "shopping" -> R.drawable.reicon_shopping
    else -> R.drawable.reicon_more
}

@Composable fun ReiconIcon(name: String, modifier: Modifier = Modifier.size(21.dp), color: Color = Forest) {
    Icon(painterResource(reiconResource(name)), contentDescription = null, modifier = modifier, tint = color)
}
