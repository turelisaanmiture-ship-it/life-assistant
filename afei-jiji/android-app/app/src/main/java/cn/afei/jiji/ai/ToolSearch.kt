package cn.afei.jiji.ai

/** User words are literal substrings, never SQL wildcard scope. */
internal fun literalLike(text: String): String = "%" + text.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%"
