package app.hausrunde

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import app.hausrunde.MainActivity.Companion.ACCENT

// Bausteine der Oberfläche

internal fun MainActivity.dp(v: Int) = (v * resources.displayMetrics.density).toInt()

internal fun MainActivity.round(color: Int, radiusDp: Int) = GradientDrawable().apply { setColor(color); cornerRadius = dp(radiusDp).toFloat() }

internal fun MainActivity.text(s: String, size: Float, color: Int = Color.WHITE, bold: Boolean = false) = TextView(this).apply {
    text = s; textSize = size; setTextColor(color)
    if (bold) typeface = Typeface.DEFAULT_BOLD
}

internal fun MainActivity.oneLine(v: TextView) = v.apply { isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END }

internal fun MainActivity.sub(s: String) = text(s, 15f, ACCENT, bold = true).apply { setPadding(0, dp(4), 0, dp(6)) }

internal fun MainActivity.button(s: String, onClick: () -> Unit) = Button(this).apply { text = s; setOnClickListener { onClick() } }

internal fun MainActivity.numberRow(label: String, value: String, decimal: Boolean, set: (String) -> Unit): View {
    val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    row.addView(text(label, 15f), LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(8) })
    row.addView(EditText(this).apply {
        setText(value)
        setTextColor(Color.WHITE)
        gravity = Gravity.END
        inputType = InputType.TYPE_CLASS_NUMBER or (if (decimal) InputType.TYPE_NUMBER_FLAG_DECIMAL else 0)
        imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_ACTION_DONE
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) = set(s.toString().replace(',', '.'))
        })
    }, LinearLayout.LayoutParams(dp(76), -2))
    return row
}

internal fun MainActivity.textRow(label: String, value: String, type: Int, set: (String) -> Unit): View {
    val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    row.addView(text(label, 15f), LinearLayout.LayoutParams(dp(120), -2))
    row.addView(EditText(this).apply {
        setText(value); setTextColor(Color.WHITE); textSize = 15f; isSingleLine = true
        inputType = type
        imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_ACTION_DONE
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) = set(s.toString())
        })
    }, LinearLayout.LayoutParams(0, -2, 1f))
    return row
}
