package com.flixisx.web

import kotlinx.browser.document
import org.w3c.dom.*

internal fun HTMLElement.node(tag: String, css: String = "", text: String = ""): HTMLElement {
    val element = document.createElement(tag) as HTMLElement
    if (css.isNotEmpty()) element.className = css
    if (text.isNotEmpty()) element.textContent = text
    appendChild(element)
    return element
}

internal fun HTMLElement.button(label: String, css: String = "", click: () -> Unit): HTMLButtonElement =
    (node("button", css, label) as HTMLButtonElement).apply {
        type = "button"
        onclick = { click() }
    }

internal fun HTMLElement.field(label: String, type: String = "text", value: String = ""): HTMLInputElement {
    val wrapper = node("label", "field")
    wrapper.node("span", text = label)
    return (wrapper.node("input") as HTMLInputElement).also {
        it.type = type
        it.value = value
        it.required = true
    }
}

internal fun HTMLElement.external(label: String, href: String, css: String = "") {
    (node("a", css, label) as HTMLAnchorElement).apply {
        this.href = href
        target = "_blank"
        rel = "noopener noreferrer"
    }
}
