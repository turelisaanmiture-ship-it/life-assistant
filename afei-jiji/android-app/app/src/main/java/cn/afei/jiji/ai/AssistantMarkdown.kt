package cn.afei.jiji.ai

import androidx.core.text.HtmlCompat
import org.intellij.markdown.MarkdownElementTypes
import org.intellij.markdown.ast.ASTNode
import org.intellij.markdown.flavours.gfm.GFMFlavourDescriptor
import org.intellij.markdown.html.HtmlGenerator
import org.intellij.markdown.parser.MarkdownParser

/** Copy the displayed prose rather than its Markdown delimiters. No HTML is executed. */
object AssistantMarkdown {
    private val strong = Regex("""(?<!\\)\*\*([^*\n]+?)\*\*""")
    /** Repair only whitespace inside paired emphasis markers; parser-identified code stays literal. */
    fun forDisplay(text: String): String {
        if (strong.findAll(text).none { it.groupValues[1].let { body -> body.isNotBlank() && body != body.trim() } }) return text
        val code = mutableListOf<IntRange>()
        val pending = ArrayDeque<ASTNode>()
        pending.add(MarkdownParser(GFMFlavourDescriptor()).buildMarkdownTreeFromString(text))
        while (pending.isNotEmpty()) {
            val node = pending.removeLast()
            if (node.type in setOf(MarkdownElementTypes.CODE_FENCE, MarkdownElementTypes.CODE_BLOCK, MarkdownElementTypes.CODE_SPAN)) code += node.startOffset until node.endOffset
            else pending.addAll(node.children)
        }
        return strong.replace(text) { match ->
            val body = match.groupValues[1]
            if (body.isBlank() || code.any { match.range.first <= it.last && match.range.last >= it.first }) match.value else "**${body.trim()}**"
        }
    }
    fun plainText(raw: String): String {
        val text = forDisplay(AssistantText.visible(raw))
        val flavour = GFMFlavourDescriptor()
        val tree = MarkdownParser(flavour).buildMarkdownTreeFromString(text)
        val html = HtmlGenerator(text, tree, flavour).generateHtml()
        return HtmlCompat.fromHtml(html, HtmlCompat.FROM_HTML_MODE_LEGACY).toString().trim()
    }
}
