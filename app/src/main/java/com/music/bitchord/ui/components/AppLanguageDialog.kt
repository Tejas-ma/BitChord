package com.music.bitchord.ui.components

import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.os.LocaleListCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.R
import com.music.bitchord.data.DisplayEncoding
import com.music.bitchord.data.DisplayMode
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.data.sources.addon.AddonAuth
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.materials.ExperimentalHazeMaterialsApi
import dev.chrisbanes.haze.materials.HazeMaterials
import java.util.Locale

/** Language tag paired with its display-name string.
 *
 * Tags carry a region (`zh-CN` / `zh-TW`, not bare `zh-Hans` / `zh-Hant`):
 * Android Views understand script qualifiers (`values-b+zh+Hant`) but the
 * shared Compose resources only match language + region, so a region-less
 * script tag shows Traditional in Settings and Simplified on the player.
 * [LocaleTags.normalizeAppTag] maps both forms to the same script downstream.
 */
data class AppLanguage(val tag: String, val nameRes: Int)

/**
 * The picker, most-used languages first.
 *
 * Tier 1 is the languages most listeners read: the English variants and the
 * major Indian languages, then the large global catalogues, ending at Filipino.
 * Tier 2 is everything else, Indian regional languages first, then the rest in
 * tag order. [LanguageTier] keeps that split visible to the UI without a second
 * list to maintain.
 */
val SUPPORTED_LANGUAGES = listOf(
    // Tier 1: most frequently used global and Indian languages.
    AppLanguage("en", R.string.english),
    AppLanguage("en-IN", R.string.english_india),
    AppLanguage("en-GB", R.string.english_uk),
    AppLanguage("hi", R.string.hindi),
    AppLanguage("bn", R.string.bengali),
    AppLanguage("mr", R.string.marathi),
    AppLanguage("te", R.string.telugu),
    AppLanguage("ta", R.string.tamil),
    AppLanguage("gu", R.string.gujarati),
    AppLanguage("ur", R.string.urdu),
    AppLanguage("kn", R.string.kannada),
    AppLanguage("ml", R.string.malayalam),
    AppLanguage("pa", R.string.punjabi),
    AppLanguage("or", R.string.odia),
    AppLanguage("as", R.string.assamese),
    AppLanguage("es", R.string.spanish),
    AppLanguage("es-419", R.string.spanish_latam),
    AppLanguage("pt", R.string.portuguese),
    AppLanguage("pt-BR", R.string.portuguese_brazil),
    AppLanguage("fr", R.string.french),
    AppLanguage("de", R.string.german),
    AppLanguage("ar", R.string.arabic),
    AppLanguage("ru", R.string.russian),
    AppLanguage("ja", R.string.japanese),
    AppLanguage("ko", R.string.korean),
    AppLanguage("zh-CN", R.string.chinese_simplified),
    AppLanguage("zh-TW", R.string.chinese_traditional),
    AppLanguage("id", R.string.indonesian),
    AppLanguage("fil", R.string.filipino),
    AppLanguage("vi", R.string.vietnamese),
    AppLanguage("th", R.string.thai),
    AppLanguage("tr", R.string.turkish),
    AppLanguage("it", R.string.italian),
    AppLanguage("pl", R.string.polish),
    AppLanguage("sv", R.string.swedish),

    // Tier 2: remaining Indian regional languages.
    AppLanguage("bho", R.string.bhojpuri),
    AppLanguage("brx", R.string.bodo),
    AppLanguage("doi", R.string.dogri),
    AppLanguage("kok", R.string.konkani),
    AppLanguage("ks", R.string.kashmiri),
    AppLanguage("mai", R.string.maithili),
    AppLanguage("mni", R.string.manipuri),
    AppLanguage("ne", R.string.nepali),
    AppLanguage("sa", R.string.sanskrit),
    AppLanguage("sat", R.string.santali),
    AppLanguage("sd", R.string.sindhi),

    // Tier 2: remaining global locales, in tag order.
    AppLanguage("af", R.string.afrikaans),
    AppLanguage("am", R.string.amharic),
    AppLanguage("az", R.string.azerbaijani),
    AppLanguage("be", R.string.belarusian),
    AppLanguage("bg", R.string.bulgarian),
    AppLanguage("bs", R.string.bosnian),
    AppLanguage("ca", R.string.catalan),
    AppLanguage("cs", R.string.czech),
    AppLanguage("da", R.string.danish),
    AppLanguage("el", R.string.greek),
    AppLanguage("es-US", R.string.spanish_us),
    AppLanguage("et", R.string.estonian),
    AppLanguage("eu", R.string.basque),
    AppLanguage("fa", R.string.persian),
    AppLanguage("fi", R.string.finnish),
    AppLanguage("fr-CA", R.string.french_canada),
    AppLanguage("gl", R.string.galician),
    AppLanguage("he", R.string.hebrew),
    AppLanguage("hr", R.string.croatian),
    AppLanguage("hu", R.string.hungarian),
    AppLanguage("hy", R.string.armenian),
    AppLanguage("is", R.string.icelandic),
    AppLanguage("ka", R.string.georgian),
    AppLanguage("kk", R.string.kazakh),
    AppLanguage("km", R.string.khmer),
    AppLanguage("ky", R.string.kyrgyz),
    AppLanguage("lo", R.string.lao),
    AppLanguage("lt", R.string.lithuanian),
    AppLanguage("lv", R.string.latvian),
    AppLanguage("mk", R.string.macedonian),
    AppLanguage("mn", R.string.mongolian),
    AppLanguage("ms", R.string.malay),
    AppLanguage("my", R.string.burmese),
    AppLanguage("nb", R.string.norwegian),
    AppLanguage("nl", R.string.dutch),
    AppLanguage("pt-PT", R.string.portuguese_portugal),
    AppLanguage("ro", R.string.romanian),
    AppLanguage("si", R.string.sinhala),
    AppLanguage("sk", R.string.slovak),
    AppLanguage("sl", R.string.slovenian),
    AppLanguage("sq", R.string.albanian),
    AppLanguage("sr", R.string.serbian),
    AppLanguage("sw", R.string.swahili),
    AppLanguage("uk", R.string.ukrainian),
    AppLanguage("uz", R.string.uzbek),
    AppLanguage("zu", R.string.zulu),

    // Optional display modes, last. These are not locales and have no
    // catalogue; selecting one keeps the language and encodes its text.
    AppLanguage(DisplayMode.MORSE.tag, R.string.morse),
    AppLanguage(DisplayMode.BINARY.tag, R.string.binary),
)

/** True for the Morse and Binary rows, which switch display rather than locale. */
val AppLanguage.isDisplayMode: Boolean
    get() = this.tag == DisplayMode.MORSE.tag || this.tag == DisplayMode.BINARY.tag


fun languageDisplayNameRes(languageTag: String): Int {
    val norm = com.music.bitchord.data.LocaleTags.normalizeAppTag(languageTag)
    return SUPPORTED_LANGUAGES.firstOrNull {
        com.music.bitchord.data.LocaleTags.normalizeAppTag(it.tag) == norm
    }?.nameRes ?: R.string.english
}

/** How much of the screen the list may take before it scrolls inside the card. */
private val LANGUAGE_LIST_MAX_HEIGHT = 340.dp

/** Taps on the title that open the hidden tester-code field. */
private const val TESTER_TAPS = 10

/** A pause longer than this between taps starts the count again. */
private const val TESTER_TAP_GAP_MS = 2_000L

/**
 * Same frosted iOS alert as [LyricsSourcesDialog], but single-select rather
 * than checkable — there's no order or multiple-participation question here,
 * just one active language, so tapping a row applies it and closes the sheet
 * immediately rather than waiting on a separate Done action.
 */
@OptIn(ExperimentalHazeMaterialsApi::class)
@Composable
fun AppLanguageDialog(
    hazeState: HazeState,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val reduceDynamicBlur by AppSettings.reduceDynamicBlur.collectAsStateWithLifecycle()
    val displayMode by AppSettings.displayMode.collectAsStateWithLifecycle()

    // Ten quick taps on the title swap this dialog for the tester-code field.
    // Hidden because it only matters to testers on phones the auth service
    // would otherwise refuse (unlocked bootloader); see AddonAuth.setTesterCode.
    var titleTaps by remember { mutableIntStateOf(0) }
    var lastTapAt by remember { mutableLongStateOf(0L) }
    var showTesterCode by remember { mutableStateOf(false) }
    if (showTesterCode) {
        TesterCodeAlert(hazeState = hazeState, onDismiss = onDismiss)
        return
    }

    val shape = RoundedCornerShape(ALERT_CORNER)
    // Full tag, with Chinese reduced to its script: regional variants such as
    // en-GB and es-419 are separate rows, so they must not compare equal to
    // their base language.
    val rawLanguage = (
        AppCompatDelegate.getApplicationLocales().get(0)?.toLanguageTag()
            ?: Locale.getDefault().toLanguageTag()
        ).replace('_', '-')
    val currentLanguage = if (rawLanguage.lowercase().startsWith("zh")) {
        com.music.bitchord.data.LocaleTags.normalizeAppTag(rawLanguage)
    } else {
        rawLanguage
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(SCRIM_COLOR)
            .clickable(
                indication = null,
                interactionSource = remember { MutableInteractionSource() },
                onClick = onDismiss,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .width(ALERT_WIDTH)
                .clip(shape)
                .then(
                    if (reduceDynamicBlur) {
                        Modifier.background(MaterialTheme.colorScheme.surface)
                    } else {
                        Modifier.optimizedHazeEffect(
                            state = hazeState,
                            style = HazeMaterials.regular(MaterialTheme.colorScheme.surface),
                        )
                    },
                )
                // Swallows the tap before it reaches the scrim behind, so
                // touching the card itself never dismisses it.
                .clickable(
                    indication = null,
                    interactionSource = remember { MutableInteractionSource() },
                    onClick = {},
                ),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 19.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = stringResource(R.string.app_language),
                    modifier = Modifier.clickable(
                        indication = null,
                        interactionSource = remember { MutableInteractionSource() },
                    ) {
                        val now = System.currentTimeMillis()
                        titleTaps = if (now - lastTapAt > TESTER_TAP_GAP_MS) 1 else titleTaps + 1
                        lastTapAt = now
                        if (titleTaps >= TESTER_TAPS) showTesterCode = true
                    },
                    style = MaterialTheme.typography.bodyLarge.copy(
                        fontSize = 17.sp,
                        fontWeight = FontWeight.W600,
                    ),
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = stringResource(R.string.app_language_description),
                    modifier = Modifier.padding(top = 4.dp),
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontSize = 13.sp,
                        lineHeight = 17.sp,
                    ),
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                )
            }

            // Capped and scrolled rather than laid out at full height, same as
            // [TranslationLanguageDialog] — sixteen rows is short enough not
            // to need that dialog's filter field, but still taller than the
            // card should get to stay centred on a phone.
            LazyColumn(modifier = Modifier.heightIn(max = LANGUAGE_LIST_MAX_HEIGHT)) {
                items(SUPPORTED_LANGUAGES, key = { it.tag }) { language ->
                    AlertRule()
                    LanguageRow(
                        language = language,
                        displayMode = displayMode,
                        selected = if (language.isDisplayMode) {
                            displayMode.tag == language.tag
                        } else {
                            displayMode == DisplayMode.NORMAL &&
                                com.music.bitchord.data.LocaleTags.normalizeAppTag(language.tag) == currentLanguage
                        },
                        onClick = {
                            val mode = DisplayMode.of(language.tag)
                            if (mode != DisplayMode.NORMAL) {
                                // Display modes keep the active language and
                                // only change how its text is drawn.
                                AppSettings.setDisplayMode(mode)
                            } else {
                                AppSettings.setDisplayMode(DisplayMode.NORMAL)
                                AppCompatDelegate.setApplicationLocales(
                                    LocaleListCompat.forLanguageTags(language.tag),
                                )
                            }
                            onDismiss()
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun LanguageRow(
    language: AppLanguage,
    displayMode: DisplayMode,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = ACTION_HEIGHT)
            .background(
                if (pressed) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.09f) else Color.Transparent,
            )
            .clickable(
                indication = null,
                interactionSource = interactionSource,
                onClick = onClick,
            )
            .padding(horizontal = 16.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = if (displayMode == DisplayMode.NORMAL) {
                stringResource(language.nameRes)
            } else {
                DisplayEncoding.encode(stringResource(language.nameRes), displayMode)
            },
            style = MaterialTheme.typography.bodyLarge.copy(
                // Encoded labels use a little less width, so a long autonym
                // still fits the alert on a narrow phone.
                fontSize = if (displayMode == DisplayMode.NORMAL) 15.sp else 12.sp,
            ),
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        if (selected) {
            Icon(
                imageVector = Icons.Rounded.Check,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(19.dp),
            )
        }
    }
}

/**
 * The hidden field itself. The saved code is never shown back: the field
 * starts empty, and the message says whether one is saved.
 */
@Composable
private fun TesterCodeAlert(hazeState: HazeState, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val saved = remember { AddonAuth.hasTesterCode() }
    var input by remember { mutableStateOf("") }
    TextValueAlert(
        hazeState = hazeState,
        title = stringResource(R.string.tester_code_title),
        message = stringResource(if (saved) R.string.tester_code_message_saved else R.string.tester_code_message),
        placeholder = stringResource(R.string.tester_code_placeholder),
        value = input,
        onValueChange = { input = it },
        saveEnabled = AddonAuth.normalizeTesterCode(input).isNotEmpty(),
        onSave = {
            if (AddonAuth.normalizeTesterCode(input).isNotEmpty()) {
                AddonAuth.setTesterCode(input)
                android.widget.Toast.makeText(context, R.string.tester_code_saved, android.widget.Toast.LENGTH_SHORT).show()
                onDismiss()
            }
        },
        onRemove = if (saved) {
            {
                AddonAuth.setTesterCode(null)
                android.widget.Toast.makeText(context, R.string.tester_code_removed, android.widget.Toast.LENGTH_SHORT).show()
                onDismiss()
            }
        } else {
            null
        },
        onDismiss = onDismiss,
    )
}
