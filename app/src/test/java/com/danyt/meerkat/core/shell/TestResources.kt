package com.danyt.meerkat.core.shell

import android.content.res.Resources
import com.danyt.meerkat.R
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element
import org.w3c.dom.NodeList

/** The app's texts, read from the file they are written in, as there is no Android in these tests. */
@Suppress("DEPRECATION") // The only way to make one.
class TestResources : Resources(null, null, null) {
    override fun getString(id: Int): String = Texts.getValue(NamesOfStrings.getValue(id))

    override fun getString(id: Int, vararg formatArgs: Any?): String = getString(id).format(*formatArgs)

    override fun getQuantityString(id: Int, quantity: Int, vararg formatArgs: Any?): String {
        val forms = Plurals.getValue(NamesOfPlurals.getValue(id))
        return forms.getValue(if (quantity == 1) "one" else "other").format(*formatArgs)
    }

    private companion object {
        val NamesOfStrings = names(R.string::class.java)
        val NamesOfPlurals = names(R.plurals::class.java)
        private val document = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(File("src/main/res/values/strings.xml"))
        val Texts = document.getElementsByTagName("string").elements()
            .associate { it.getAttribute("name") to unescape(it.textContent) }
        val Plurals = document.getElementsByTagName("plurals").elements().associate { plural ->
            plural.getAttribute("name") to plural.getElementsByTagName("item").elements()
                .associate { it.getAttribute("quantity") to unescape(it.textContent) }
        }

        fun names(type: Class<*>) = type.fields.associate { it.getInt(null) to it.name }

        fun NodeList.elements() = List(length) { item(it) as Element }

        fun unescape(text: String) = Regex("\\\\(u[0-9a-fA-F]{4}|.)").replace(text) { match ->
            val code = match.groupValues[1]
            when {
                code.length > 1 -> code.drop(1).toInt(16).toChar().toString()
                code == "n" -> "\n"
                else -> code
            }
        }
    }
}
