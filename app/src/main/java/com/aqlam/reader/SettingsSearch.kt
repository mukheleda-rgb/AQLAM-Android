package com.aqlam.reader

import android.content.res.Configuration
import android.content.res.Resources
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.ImeAction
import java.util.Locale

@Composable
internal fun aqlamResources(arabic: Boolean): Resources {
    val context = LocalContext.current
    val system = LocalConfiguration.current
    return remember(context, system, arabic) {
        val configuration = Configuration(system).apply {
            setLocale(if (arabic) Locale.forLanguageTag("ar") else Locale.ENGLISH)
        }
        context.createConfigurationContext(configuration).resources
    }
}

@Composable
internal fun aqlamString(@StringRes id: Int, arabic: Boolean, vararg args: Any): String {
    val resources = aqlamResources(arabic)
    return if (args.isEmpty()) resources.getString(id) else resources.getString(id, *args)
}

@Composable
internal fun SettingsSearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    arabic: Boolean,
    modifier: Modifier = Modifier,
) {
    OutlinedTextField(
        value = query,
        onValueChange = { onQueryChange(it.take(SettingsSearch.MAX_QUERY_CHARS)) },
        modifier = modifier.fillMaxWidth(),
        label = { Text(aqlamString(R.string.settings_search_hint, arabic)) },
        trailingIcon = {
            if (query.isNotEmpty()) {
                IconButton(onClick = { onQueryChange("") }) {
                    Icon(
                        painterResource(R.drawable.ic_aqlam_close),
                        aqlamString(R.string.settings_search_clear, arabic),
                    )
                }
            }
        },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
    )
}

internal enum class SettingsSectionKey {
    APPEARANCE, TYPOGRAPHY, LIBRARY, HOME, READER, LANGUAGE, BOOK_ACCESS, ERROR_LOG, BACKUP,
}

internal object SettingsSearch {
    const val MAX_QUERY_CHARS = 160

    private val terms = linkedMapOf(
        SettingsSectionKey.APPEARANCE to (
            "appearance theme color dark mode night reduce motion background unified panoramic image crop height " +
                "position dim blur built-in wallpaper color filter • المظهر الثيم لون ألوان " +
                "الوضع الليلي ليلي داكن تقليل الحركة خلفية خلفيات مدمجة فلتر مرشح موحدة " +
                "بانورامية صورة قص ارتفاع موضع تعتيم تمويه"
            ),
        SettingsSectionKey.TYPOGRAPHY to (
            "typography font fonts current import license otf ttf serif sans monospace saved el messiri • " +
                "خط خطوط الخطوط الخط الحالي استيراد الخط ترخيص نسخي بسيط أحادي الخطوط المحفوظة المسيري"
            ),
        SettingsSectionKey.LIBRARY to (
            "cards library card corners rounded covers size opacity transparency book grid view • " +
                "البطاقات المكتبة استدارة زوايا حجم غلاف أغلفة الأغلفة شفافية عرض شبكة بطاقات الكتب"
            ),
        SettingsSectionKey.HOME to (
            "home motion arrange order sections tabs transition animation effect fade scale slide tab bar position top bottom navigation " +
                "• الرئيسية حركة تأثيرات ترتيب أقسام تبويبات انتقال تلاشي تكبير انزلاق شريط موضع أعلى أسفل تنقل"
            ),
        SettingsSectionKey.READER to (
            "reader reading preferences fonts text size margins spacing paper fullscreen bottom toolbar controls " +
                "opacity zoom reminders • القارئ قراءة القراءة تفضيلات خط الخطوط حجم النص هوامش تباعد ورق " +
                "ملء الشاشة شريط أدوات تحكم سفلية شفافية تكبير تذكير تذكيرات"
            ),
        SettingsSectionKey.LANGUAGE to "language arabic english اللغة لغة العربية عربى الإنجليزية انجليزي",
        SettingsSectionKey.BOOK_ACCESS to (
            "book access choose folder directory import storage full scan permission legacy grant unlink • " +
                "الوصول إلى الكتب اختيار مجلد مجلدات استيراد فحص شامل ذاكرة الذاكرة إذن صلاحية منح فك الربط قديم"
            ),
        SettingsSectionKey.ERROR_LOG to (
            "error log diagnostics report export troubleshooting • سجل الأخطاء خطأ تشخيص تصدير محلي مشاكل أعطال"
            ),
        SettingsSectionKey.BACKUP to (
            "backup back up restore recovery archive export import transfer zip json • " +
                "نسخ احتياطي النسخ الاحتياطي استعادة نسخة استرجاع أرشيف تصدير استيراد نقل"
            ),
    ).mapValues { (_, words) -> LibrarySearchTerms.normalized(words, 600).split(' ').toSet() }

    /** Searches both languages regardless of current UI. Require all words in one section. */
    fun matches(query: String): Set<SettingsSectionKey> {
        val words = LibrarySearchTerms.normalized(query, MAX_QUERY_CHARS).split(' ').filter { it.isNotBlank() }
        if (words.isEmpty()) return terms.keys.toSet()
        return terms.filterValues { section ->
            words.all { word -> section.any { keyword -> keyword.startsWith(word) } }
        }.keys
    }
}
