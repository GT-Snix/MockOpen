package app.folio

/**
 * A fillable field of a PDF form (AcroForm), as read from one source file.
 *
 * [value] is the field's value in the file: the text for [FieldKind.Text], the chosen option for
 * [FieldKind.Choice], and for check boxes and radio buttons the on-value of the widget that is on, or "Off".
 * The user's changes are kept apart, in [Document.values], until the document is saved.
 */
data class FormField(
    /** Fully qualified name, unique within its file ("address.city"). */
    val name: String,
    /** The last part of the name, shown to the user. */
    val label: String,
    val kind: FieldKind,
    val value: String,
    /** For [FieldKind.Choice]: the values pdfbox accepts, and what to show for each (same length). */
    val options: List<String> = emptyList(),
    val optionLabels: List<String> = options,
    val multiline: Boolean = false,
    val readOnly: Boolean = false,
    /** Most characters a text field takes, or -1 for no limit. */
    val maxLen: Int = -1,
    val widgets: List<Widget>,
)

enum class FieldKind { Text, Check, Radio, Choice }

/**
 * Where a field shows on a page: [index] is the page of the source file, [rect] is in mark space (fractions
 * of the page as the PDF displays it). For check boxes and radio buttons, [onValue] is the value the field
 * takes when this widget is on.
 */
data class Widget(val index: Int, val rect: NRect, val onValue: String? = null)

/** A field of one source of a Document. */
data class FieldRef(val sourceId: Int, val name: String)

/** One widget of a field on a page, as the viewer draws it. [changed] means the user set its value in MockOpen. */
data class FieldView(val ref: FieldRef, val spec: FormField, val widget: Widget, val value: String, val changed: Boolean) {
    /** For check boxes and radio buttons: is this widget on? */
    val on: Boolean get() = widget.onValue != null && value == widget.onValue

    /** What the field shows: the chosen option's label for a list, the value otherwise. */
    val shown: String
        get() = if (spec.kind == FieldKind.Choice) spec.optionLabels.getOrNull(spec.options.indexOf(value)) ?: value else value
}

/** What a save writes besides the pages. */
data class SaveOptions(
    /** Field values per source id, by field name. */
    val values: Map<Int, Map<String, String>> = emptyMap(),
    /** Encrypt with AES-256; anyone opening the file needs this password. Null writes an unprotected file. */
    val password: String? = null,
    /** Draw the fields into the pages, so the result is no longer a fillable form. */
    val flatten: Boolean = false,
)
