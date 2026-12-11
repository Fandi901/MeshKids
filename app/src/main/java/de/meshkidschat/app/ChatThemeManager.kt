package de.meshkidschat.app

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

enum class ChatTheme(
    val id: String,
    val labelKey: String,
    val subtitleKey: String,
    val baseColor: Color,
    val patternColor: Color,
    val accentColor: Color,
    val incomingBubbleColor: Color = Color.White,
    val incomingTextColor: Color = Color(0xFF111111),
    val bubbleBorderColor: Color? = null,
    val bubbleBorderWidth: Dp = 0.dp,
    val messageFontSize: TextUnit = 18.sp,
    val messageLineHeight: TextUnit = 24.sp,
    val bubbleHorizontalPadding: Dp = 16.dp,
    val bubbleVerticalPadding: Dp = 12.dp,
    val isSeniorFriendly: Boolean = false
) {
    CLASSIC(
        id = "classic",
        labelKey = "Classic",
        subtitleKey = "Standard",
        baseColor = Color(0xFFF4F8FB),
        patternColor = Color.Transparent,
        accentColor = Color(0xFF1E88E5)
    ),
    DOODLE(
        id = "doodle",
        labelKey = "Doodle",
        subtitleKey = "Spiel & Spaß",
        baseColor = Color(0xFFFFFBF0),
        patternColor = Color(0xFFE6D7B8),
        accentColor = Color(0xFFD99B26)
    ),
    SPACE(
        id = "space",
        labelKey = "Weltraum",
        subtitleKey = "Entdecker",
        baseColor = Color(0xFFF0F5FC),
        patternColor = Color(0xFFC5D5EA),
        accentColor = Color(0xFF3B6998)
    ),
    MAGIC_FOREST(
        id = "forest",
        labelKey = "Zauberwald",
        subtitleKey = "Fantasie",
        baseColor = Color(0xFFFCF2F7),
        patternColor = Color(0xFFE8C6D8),
        accentColor = Color(0xFFD97AA6)
    ),
    SKATER(
        id = "skater",
        labelKey = "Skater & Comic",
        subtitleKey = "Cool & Bunt",
        baseColor = Color(0xFFF0F9F8),
        patternColor = Color(0xFFBEE0DC),
        accentColor = Color(0xFF2E8B82)
    ),
    NATURE_BOTANIC(
        id = "botanic",
        labelKey = "Natur & Botanik",
        subtitleKey = "Warm & Ruhig",
        baseColor = Color(0xFFEFF4EE),
        patternColor = Color(0xFFC7D6C4),
        accentColor = Color(0xFF4A7250),
        incomingBubbleColor = Color(0xFFFCFDFB),
        incomingTextColor = Color(0xFF142416),
        bubbleBorderColor = Color(0xFFB5C7B2),
        bubbleBorderWidth = 1.dp,
        messageFontSize = 19.sp,
        messageLineHeight = 26.sp,
        isSeniorFriendly = true
    ),
    CLASSIC_PAPER(
        id = "paper",
        labelKey = "Klassisch & Papier",
        subtitleKey = "Buchseite / Kontrast",
        baseColor = Color(0xFFFAF6EE),
        patternColor = Color(0xFFE3DAC9),
        accentColor = Color(0xFF6D5538),
        incomingBubbleColor = Color(0xFFFFFEFA),
        incomingTextColor = Color(0xFF0F0D0A),
        bubbleBorderColor = Color(0xFF9C8970),
        bubbleBorderWidth = 1.5.dp,
        messageFontSize = 20.sp,
        messageLineHeight = 27.sp,
        bubbleHorizontalPadding = 18.dp,
        bubbleVerticalPadding = 14.dp,
        isSeniorFriendly = true
    ),
    CLEAR_CONTRAST(
        id = "clear_contrast",
        labelKey = "Klar & Kontrastreich",
        subtitleKey = "Senioren-Modus Pur",
        baseColor = Color(0xFFEBF0F5),
        patternColor = Color(0xFF7D93AA),
        accentColor = Color(0xFF163A5F),
        incomingBubbleColor = Color.White,
        incomingTextColor = Color.Black,
        bubbleBorderColor = Color(0xFF2C4D6E),
        bubbleBorderWidth = 2.dp,
        messageFontSize = 21.sp,
        messageLineHeight = 29.sp,
        bubbleHorizontalPadding = 20.dp,
        bubbleVerticalPadding = 15.dp,
        isSeniorFriendly = true
    );

    companion object {
        fun fromId(id: String?): ChatTheme =
            entries.firstOrNull { it.id == id } ?: CLASSIC
    }
}

object ChatThemeManager {
    private const val PREFS = "meshkids_ui_theme"
    private const val KEY_THEME = "selected_chat_theme"
    private var initialized = false

    var current: ChatTheme by mutableStateOf(ChatTheme.CLASSIC)
        private set

    @Synchronized
    fun init(context: Context) {
        if (initialized) return
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        current = ChatTheme.fromId(prefs.getString(KEY_THEME, ChatTheme.CLASSIC.id))
        initialized = true
    }

    fun set(context: Context, theme: ChatTheme) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_THEME, theme.id).apply()
        current = theme
        initialized = true
    }
}

@Composable
fun ChatThemedBackground(
    theme: ChatTheme = ChatThemeManager.current,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(theme.baseColor)
    ) {
        when (theme) {
            ChatTheme.CLASSIC -> Unit
            ChatTheme.CLEAR_CONTRAST -> {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val inset = 8.dp.toPx()
                    drawRoundRect(
                        color = theme.patternColor.copy(alpha = 0.45f),
                        topLeft = Offset(inset, inset),
                        size = Size(size.width - inset * 2f, size.height - inset * 2f),
                        cornerRadius = CornerRadius(14.dp.toPx(), 14.dp.toPx()),
                        style = Stroke(width = 2.dp.toPx())
                    )
                }
            }
            ChatTheme.CLASSIC_PAPER -> {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val lineStep = 14.dp.toPx()
                    val linenColor = theme.patternColor.copy(alpha = 0.35f)
                    val strokeThin = 0.8.dp.toPx()
                    var y = 0f
                    while (y < size.height) {
                        drawLine(linenColor, Offset(0f, y), Offset(size.width, y), strokeWidth = strokeThin)
                        y += lineStep
                    }
                    var x = 0f
                    while (x < size.width) {
                        drawLine(linenColor.copy(alpha = 0.22f), Offset(x, 0f), Offset(x, size.height), strokeWidth = strokeThin)
                        x += lineStep * 2f
                    }
                    drawPaperCornerOrnaments(theme.patternColor)
                }
            }
            else -> {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val step = 112.dp.toPx()
                    val stroke = Stroke(width = 1.6.dp.toPx())
                    val cols = (size.width / step).toInt() + 2
                    val rows = (size.height / step).toInt() + 2

                    for (r in 0 until rows) {
                        for (c in 0 until cols) {
                            val offsetX = if (r % 2 == 1) step * 0.5f else 0f
                            val cx = c * step + offsetX
                            val cy = r * step
                            val variant = (r + c) % 3
                            when (theme) {
                                ChatTheme.DOODLE -> drawDoodleMotif(cx, cy, variant, theme.patternColor, stroke)
                                ChatTheme.SPACE -> drawSpaceMotif(cx, cy, variant, theme.patternColor, stroke)
                                ChatTheme.MAGIC_FOREST -> drawForestMotif(cx, cy, variant, theme.patternColor, stroke)
                                ChatTheme.SKATER -> drawSkaterMotif(cx, cy, variant, theme.patternColor, stroke)
                                ChatTheme.NATURE_BOTANIC -> drawBotanicMotif(cx, cy, variant, theme.patternColor, stroke)
                                else -> Unit
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun DrawScope.drawPaperCornerOrnaments(color: Color) {
    val margin = 12.dp.toPx()
    val len = 26.dp.toPx()
    val inner = 6.dp.toPx()
    val stroke = Stroke(width = 1.4.dp.toPx())

    drawLine(color, Offset(margin, margin), Offset(margin + len, margin), stroke.width)
    drawLine(color, Offset(margin, margin), Offset(margin, margin + len), stroke.width)
    drawRect(color, topLeft = Offset(margin + inner, margin + inner), size = Size(6.dp.toPx(), 6.dp.toPx()), style = stroke)

    drawLine(color, Offset(size.width - margin, margin), Offset(size.width - margin - len, margin), stroke.width)
    drawLine(color, Offset(size.width - margin, margin), Offset(size.width - margin, margin + len), stroke.width)
    drawRect(color, topLeft = Offset(size.width - margin - inner - 6.dp.toPx(), margin + inner), size = Size(6.dp.toPx(), 6.dp.toPx()), style = stroke)

    drawLine(color, Offset(margin, size.height - margin), Offset(margin + len, size.height - margin), stroke.width)
    drawLine(color, Offset(margin, size.height - margin), Offset(margin, size.height - margin - len), stroke.width)
    drawRect(color, topLeft = Offset(margin + inner, size.height - margin - inner - 6.dp.toPx()), size = Size(6.dp.toPx(), 6.dp.toPx()), style = stroke)

    drawLine(color, Offset(size.width - margin, size.height - margin), Offset(size.width - margin - len, size.height - margin), stroke.width)
    drawLine(color, Offset(size.width - margin, size.height - margin), Offset(size.width - margin, size.height - margin - len), stroke.width)
    drawRect(color, topLeft = Offset(size.width - margin - inner - 6.dp.toPx(), size.height - margin - inner - 6.dp.toPx()), size = Size(6.dp.toPx(), 6.dp.toPx()), style = stroke)
}

private fun DrawScope.drawBotanicMotif(cx: Float, cy: Float, variant: Int, color: Color, stroke: Stroke) {
    val s = 15.dp.toPx()
    when (variant) {
        0 -> {
            drawLine(color, Offset(cx - s, cy + s * 0.6f), Offset(cx + s, cy - s * 0.6f), stroke.width)
            drawOval(color, topLeft = Offset(cx - s * 0.6f, cy - s * 0.25f), size = Size(s * 0.55f, s * 0.28f), style = stroke)
            drawOval(color, topLeft = Offset(cx + s * 0.05f, cy + s * 0.05f), size = Size(s * 0.55f, s * 0.28f), style = stroke)
            drawOval(color, topLeft = Offset(cx + s * 0.2f, cy - s * 0.65f), size = Size(s * 0.55f, s * 0.28f), style = stroke)
        }
        1 -> {
            val petalR = s * 0.24f
            val dist = s * 0.45f
            for (i in 0 until 6) {
                val angle = (i * 60.0) * PI / 180.0
                val px = cx + (dist * cos(angle)).toFloat()
                val py = cy + (dist * sin(angle)).toFloat()
                drawCircle(color = color, radius = petalR, center = Offset(px, py), style = stroke)
            }
            drawCircle(color = color, radius = s * 0.22f, center = Offset(cx, cy), style = stroke)
        }
        else -> {
            val path = Path().apply {
                moveTo(cx - s * 0.8f, cy + s * 0.4f)
                quadraticBezierTo(cx, cy - s * 0.8f, cx + s * 0.8f, cy - s * 0.4f)
                quadraticBezierTo(cx, cy + s * 0.8f, cx - s * 0.8f, cy + s * 0.4f)
            }
            drawPath(path, color = color, style = stroke)
            drawLine(color, Offset(cx - s * 0.65f, cy + s * 0.32f), Offset(cx + s * 0.65f, cy - s * 0.32f), stroke.width)
        }
    }
}

private fun DrawScope.drawStar(cx: Float, cy: Float, radius: Float, color: Color, stroke: Stroke) {
    val path = Path()
    for (i in 0 until 10) {
        val r = if (i % 2 == 0) radius else radius * 0.45f
        val angle = (i * 36.0 - 90.0) * PI / 180.0
        val x = cx + (r * cos(angle)).toFloat()
        val y = cy + (r * sin(angle)).toFloat()
        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
    path.close()
    drawPath(path, color = color, style = stroke)
}

private fun DrawScope.drawDoodleMotif(cx: Float, cy: Float, variant: Int, color: Color, stroke: Stroke) {
    val s = 14.dp.toPx()
    when (variant) {
        0 -> drawStar(cx, cy, s, color, stroke)
        1 -> {
            drawCircle(color = color, radius = s * 0.75f, center = Offset(cx, cy), style = stroke)
            drawCircle(color = color, radius = 1.5.dp.toPx(), center = Offset(cx - s * 0.25f, cy - s * 0.15f))
            drawCircle(color = color, radius = 1.5.dp.toPx(), center = Offset(cx + s * 0.25f, cy - s * 0.15f))
        }
        else -> {
            val path = Path().apply {
                moveTo(cx - s, cy)
                lineTo(cx + s, cy - s * 0.6f)
                lineTo(cx + s * 0.3f, cy + s * 0.7f)
                close()
            }
            drawPath(path, color = color, style = stroke)
        }
    }
}

private fun DrawScope.drawSpaceMotif(cx: Float, cy: Float, variant: Int, color: Color, stroke: Stroke) {
    val s = 15.dp.toPx()
    when (variant) {
        0 -> {
            drawCircle(color = color, radius = s * 0.6f, center = Offset(cx, cy), style = stroke)
            drawOval(color = color, topLeft = Offset(cx - s * 1.1f, cy - s * 0.25f), size = Size(s * 2.2f, s * 0.5f), style = stroke)
        }
        1 -> drawStar(cx, cy, s * 0.8f, color, stroke)
        else -> {
            drawCircle(color = color, radius = s * 0.65f, center = Offset(cx, cy), style = stroke)
            drawCircle(color = color, radius = 2.dp.toPx(), center = Offset(cx + s * 0.9f, cy - s * 0.7f))
        }
    }
}

private fun DrawScope.drawForestMotif(cx: Float, cy: Float, variant: Int, color: Color, stroke: Stroke) {
    val s = 14.dp.toPx()
    when (variant) {
        0 -> {
            drawArc(color = color, startAngle = 180f, sweepAngle = 180f, useCenter = false, topLeft = Offset(cx - s, cy - s * 0.5f), size = Size(s * 2f, s * 1.4f), style = stroke)
            drawArc(color = color, startAngle = 180f, sweepAngle = 180f, useCenter = false, topLeft = Offset(cx - s * 0.65f, cy - s * 0.2f), size = Size(s * 1.3f, s * 0.9f), style = stroke)
        }
        1 -> drawStar(cx, cy, s * 0.85f, color, stroke)
        else -> {
            val path = Path().apply {
                moveTo(cx, cy + s * 0.7f)
                cubicTo(cx - s * 1.1f, cy, cx - s * 0.5f, cy - s * 0.9f, cx, cy - s * 0.3f)
                cubicTo(cx + s * 0.5f, cy - s * 0.9f, cx + s * 1.1f, cy, cx, cy + s * 0.7f)
            }
            drawPath(path, color = color, style = stroke)
        }
    }
}

private fun DrawScope.drawSkaterMotif(cx: Float, cy: Float, variant: Int, color: Color, stroke: Stroke) {
    val s = 15.dp.toPx()
    when (variant) {
        0 -> {
            drawRoundRect(color = color, topLeft = Offset(cx - s, cy - s * 0.25f), size = Size(s * 2f, s * 0.5f), cornerRadius = CornerRadius(s * 0.25f, s * 0.25f), style = stroke)
            drawCircle(color = color, radius = 2.5.dp.toPx(), center = Offset(cx - s * 0.55f, cy + s * 0.42f), style = stroke)
            drawCircle(color = color, radius = 2.5.dp.toPx(), center = Offset(cx + s * 0.55f, cy + s * 0.42f), style = stroke)
        }
        1 -> {
            val path = Path().apply {
                moveTo(cx + s * 0.2f, cy - s * 0.8f)
                lineTo(cx - s * 0.4f, cy + s * 0.05f)
                lineTo(cx + s * 0.05f, cy + s * 0.05f)
                lineTo(cx - s * 0.2f, cy + s * 0.8f)
                lineTo(cx + s * 0.4f, cy - s * 0.05f)
                lineTo(cx - s * 0.05f, cy - s * 0.05f)
                close()
            }
            drawPath(path, color = color, style = stroke)
        }
        else -> {
            drawRoundRect(color = color, topLeft = Offset(cx - s * 0.8f, cy - s * 0.55f), size = Size(s * 1.6f, s * 1.0f), cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx()), style = stroke)
        }
    }
}

enum class AvatarCategory(val label: String) {
    ALL("Alle"),
    PEOPLE("Personen"),
    ANIMALS("Tiere")
}

enum class ComicAvatarOption(
    val id: String,
    val label: String,
    val category: AvatarCategory,
    val bgColor: Color,
    val borderColor: Color,
    val primaryColor: Color,
    val secondaryColor: Color,
    val kind: Kind
) {
    KID_BOY_CAP("kid_boy_cap", "Junge (Mütze)", AvatarCategory.PEOPLE, Color(0xFFD6EAF8), Color(0xFF2E86C1), Color(0xFFFAD7A0), Color(0xFFD35400), Kind.KID_CAP),
    KID_GIRL_PIGTAILS("kid_girl_pigtails", "Mädchen (Zöpfe)", AvatarCategory.PEOPLE, Color(0xFFFADBD8), Color(0xFFC0392B), Color(0xFFF5CBA7), Color(0xFF6E2C00), Kind.KID_PIGTAILS),
    KID_CURLS("kid_curls", "Kind (Locken)", AvatarCategory.PEOPLE, Color(0xFFFEF0C7), Color(0xFFD68910), Color(0xFFEDBB99), Color(0xFF2C3E50), Kind.KID_CURLS),
    TEEN_COOL("teen_cool", "Teen (Cool)", AvatarCategory.PEOPLE, Color(0xFFD1F2EB), Color(0xFF148F77), Color(0xFFFDEBD0), Color(0xFF1F618D), Kind.TEEN_COOL),
    ADULT_WOMAN("adult_woman", "Mama / Frau", AvatarCategory.PEOPLE, Color(0xFFF5EEF8), Color(0xFF8E44AD), Color(0xFFF5CBA7), Color(0xFF784212), Kind.ADULT_WOMAN),
    ADULT_MAN("adult_man", "Papa / Mann", AvatarCategory.PEOPLE, Color(0xFFEBF5FB), Color(0xFF21618C), Color(0xFFFAD7A0), Color(0xFF4A235A), Kind.ADULT_MAN),
    SENIOR_GRANDMA("senior_grandma", "Oma", AvatarCategory.PEOPLE, Color(0xFFFDEDEC), Color(0xFFA93226), Color(0xFFFAE5D3), Color(0xFFB0BEC5), Kind.SENIOR_GRANDMA),
    SENIOR_GRANDPA("senior_grandpa", "Opa", AvatarCategory.PEOPLE, Color(0xFFEAFAF1), Color(0xFF1E8449), Color(0xFFF5CBA7), Color(0xFF90A4AE), Kind.SENIOR_GRANDPA),

    ANIMAL_FOX("animal_fox", "Fuchs", AvatarCategory.ANIMALS, Color(0xFFFEF5E7), Color(0xFFE67E22), Color(0xFFEB984E), Color(0xFFFEF9E7), Kind.FOX),
    ANIMAL_CAT("animal_cat", "Kätzchen", AvatarCategory.ANIMALS, Color(0xFFFDF2E9), Color(0xFFD35400), Color(0xFFEBEDEF), Color(0xFFF5B7B1), Kind.CAT),
    ANIMAL_DOG("animal_dog", "Hund", AvatarCategory.ANIMALS, Color(0xFFF4ECF7), Color(0xFF7D3C98), Color(0xFFAF7AC5), Color(0xFF5B2C6F), Kind.DOG),
    ANIMAL_BEAR("animal_bear", "Bär", AvatarCategory.ANIMALS, Color(0xFFEBEDEF), Color(0xFF5D4037), Color(0xFFA1887F), Color(0xFF6D4C41), Kind.BEAR),
    ANIMAL_RABBIT("animal_rabbit", "Hase", AvatarCategory.ANIMALS, Color(0xFFEAFAF1), Color(0xFF27AE60), Color(0xFFFDFEFE), Color(0xFFF5B7B1), Kind.RABBIT),
    ANIMAL_OWL("animal_owl", "Eule", AvatarCategory.ANIMALS, Color(0xFFEBF5FB), Color(0xFF2E86C1), Color(0xFF5DADE2), Color(0xFFF39C12), Kind.OWL),

    GROUP_HOUSE("group_house", "Haus", AvatarCategory.ALL, Color(0xFFFFF8E1), Color(0xFFE65100), Color(0xFFFFCC80), Color(0xFFD84315), Kind.GROUP_HOUSE),
    GROUP_CITY("group_city", "Stadt", AvatarCategory.ALL, Color(0xFFE3F2FD), Color(0xFF1565C0), Color(0xFF90CAF9), Color(0xFF546E7A), Kind.GROUP_CITY),
    GROUP_TENT("group_tent", "Zelt", AvatarCategory.ALL, Color(0xFFE8F5E9), Color(0xFF2E7D32), Color(0xFF66BB6A), Color(0xFFFFB300), Kind.GROUP_TENT),
    GROUP_MOUNTAIN("group_mountain", "Berge", AvatarCategory.ALL, Color(0xFFEDE7F6), Color(0xFF5E35B1), Color(0xFF9575CD), Color(0xFFFFFFFF), Kind.GROUP_MOUNTAIN),
    GROUP_CAMPFIRE("group_campfire", "Lagerfeuer", AvatarCategory.ALL, Color(0xFFFBE9E7), Color(0xFFBF360C), Color(0xFFFF8A65), Color(0xFFFFCA28), Kind.GROUP_CAMPFIRE),
    GROUP_CASTLE("group_castle", "Burg", AvatarCategory.ALL, Color(0xFFF3E5F5), Color(0xFF4A148C), Color(0xFF9E9E9E), Color(0xFF7B1FA2), Kind.GROUP_CASTLE),
    GROUP_LIGHTHOUSE("group_lighthouse", "Leuchtturm", AvatarCategory.ALL, Color(0xFFE0F7FA), Color(0xFF006064), Color(0xFFE53935), Color(0xFFFFEB3B), Kind.GROUP_LIGHTHOUSE),
    GROUP_WINDMILL("group_windmill", "Windmühle", AvatarCategory.ALL, Color(0xFFFFFDE7), Color(0xFFF57F17), Color(0xFFD7CCC8), Color(0xFF8D6E63), Kind.GROUP_WINDMILL),
    GROUP_FOREST("group_forest", "Wald", AvatarCategory.ALL, Color(0xFFE8F5E9), Color(0xFF1B5E20), Color(0xFF2E7D32), Color(0xFF66BB6A), Kind.GROUP_FOREST),
    GROUP_LAKE("group_lake", "See", AvatarCategory.ALL, Color(0xFFE1F5FE), Color(0xFF0277BD), Color(0xFF29B6F6), Color(0xFF81C784), Kind.GROUP_LAKE),

    CONTACT_CAR("contact_car", "PKW", AvatarCategory.ALL, Color(0xFFE3F2FD), Color(0xFF1565C0), Color(0xFF1E88E5), Color(0xFF90CAF9), Kind.CONTACT_CAR),
    CONTACT_TRUCK("contact_truck", "LKW", AvatarCategory.ALL, Color(0xFFECEFF1), Color(0xFF37474F), Color(0xFF455A64), Color(0xFFFFA726), Kind.CONTACT_TRUCK),
    CONTACT_BIKE("contact_bike", "Fahrrad", AvatarCategory.ALL, Color(0xFFE8F5E9), Color(0xFF2E7D32), Color(0xFF2E7D32), Color(0xFF1B5E20), Kind.CONTACT_BIKE),
    CONTACT_MAILBOX("contact_mailbox", "Briefkasten", AvatarCategory.ALL, Color(0xFFFFF8E1), Color(0xFFE65100), Color(0xFF1976D2), Color(0xFFFFCA28), Kind.CONTACT_MAILBOX);

    enum class Kind {
        KID_CAP, KID_PIGTAILS, KID_CURLS, TEEN_COOL,
        ADULT_WOMAN, ADULT_MAN, SENIOR_GRANDMA, SENIOR_GRANDPA,
        FOX, CAT, DOG, BEAR, RABBIT, OWL,
        GROUP_HOUSE, GROUP_CITY, GROUP_TENT, GROUP_MOUNTAIN, GROUP_CAMPFIRE,
        GROUP_CASTLE, GROUP_LIGHTHOUSE, GROUP_WINDMILL, GROUP_FOREST, GROUP_LAKE,
        CONTACT_CAR, CONTACT_TRUCK, CONTACT_BIKE, CONTACT_MAILBOX
    }

    companion object {
        val groupOptions: List<ComicAvatarOption>
            get() = listOf(
                GROUP_HOUSE, GROUP_CITY, GROUP_TENT, GROUP_MOUNTAIN, GROUP_CAMPFIRE,
                GROUP_CASTLE, GROUP_LIGHTHOUSE, GROUP_WINDMILL, GROUP_FOREST, GROUP_LAKE
            )

        val contactExtraOptions: List<ComicAvatarOption>
            get() = listOf(CONTACT_CAR, CONTACT_TRUCK, CONTACT_BIKE, CONTACT_MAILBOX)

        fun fromId(id: String?): ComicAvatarOption? =
            entries.firstOrNull { it.id == id }

        fun defaultForKey(senderKey: String, isGroup: Boolean = false, isSelf: Boolean = false): ComicAvatarOption {
            val clean = senderKey.trim().lowercase()
            if (isGroup) {
                return when {
                    listOf("haus", "familie", "zuhause", "home").any { clean.contains(it) } -> GROUP_HOUSE
                    listOf("stadt", "pott", "essen", "city", "dorf").any { clean.contains(it) } -> GROUP_CITY
                    listOf("zelt", "camping", "camp").any { clean.contains(it) } -> GROUP_TENT
                    listOf("berg", "tour", "rad", "wander").any { clean.contains(it) } -> GROUP_MOUNTAIN
                    listOf("feuer", "grill").any { clean.contains(it) } -> GROUP_CAMPFIRE
                    else -> {
                        val gh = clean.fold(0) { acc, ch -> (acc * 31 + ch.code) and 0x7FFFFFFF }
                        groupOptions[gh % groupOptions.size]
                    }
                }
            }
            if (isSelf) return KID_BOY_CAP
            val h = clean.fold(0) { acc, ch -> (acc * 31 + ch.code) and 0x7FFFFFFF }
            // Nur Personen/Tiere, keine Gruppen-Symbole (Haus, Zelt …) für einzelne Kontakte
            val personOptions = entries.filterNot { it in groupOptions || it in contactExtraOptions }
            return personOptions[h % personOptions.size]
        }
    }
}

object AvatarSelectionManager {
    private const val PREFS = "meshkids_avatars_v1"
    private const val KEY_SELF = "avatar_self"
    private const val PREFIX_CONTACT = "avatar_contact_"
    private var initialized = false

    var selfAvatarId: String by mutableStateOf(ComicAvatarOption.KID_BOY_CAP.id)
        private set

    internal val contactAvatarsMap = mutableStateMapOf<String, String>()

    @Synchronized
    fun init(context: Context) {
        if (initialized) return
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        selfAvatarId = prefs.getString(KEY_SELF, ComicAvatarOption.KID_BOY_CAP.id)
            ?: ComicAvatarOption.KID_BOY_CAP.id
        contactAvatarsMap.clear()
        prefs.all.forEach { (k, v) ->
            if (k.startsWith(PREFIX_CONTACT) && v is String) {
                contactAvatarsMap[k.removePrefix(PREFIX_CONTACT)] = v
            }
        }
        initialized = true
    }

    fun getSelfAvatar(): ComicAvatarOption =
        ComicAvatarOption.fromId(selfAvatarId) ?: ComicAvatarOption.KID_BOY_CAP

    fun setSelfAvatar(context: Context, option: ComicAvatarOption) {
        init(context)
        selfAvatarId = option.id
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_SELF, option.id).apply()
    }

    fun getContactAvatar(contactKey: String, fallbackName: String = "", isGroup: Boolean = false): ComicAvatarOption {
        val normKey = contactKey.trim().lowercase()
        val savedId = contactAvatarsMap[normKey] ?: contactAvatarsMap[contactKey.trim()]
        return ComicAvatarOption.fromId(savedId)
            ?: ComicAvatarOption.defaultForKey(fallbackName.ifBlank { contactKey }, isGroup = isGroup, isSelf = false)
    }

    /** true, wenn für den Schlüssel ein Avatar fest gewählt wurde (sonst automatisch). */
    fun hasContactAvatar(contactKey: String): Boolean {
        val normKey = contactKey.trim().lowercase()
        return ComicAvatarOption.fromId(contactAvatarsMap[normKey] ?: contactAvatarsMap[contactKey.trim()]) != null
    }

    fun setContactAvatar(context: Context, contactKey: String, optionId: String?) {
        init(context)
        val normKey = contactKey.trim().lowercase()
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (optionId == null || ComicAvatarOption.fromId(optionId) == null) {
            contactAvatarsMap.remove(normKey)
            contactAvatarsMap.remove(contactKey.trim())
            prefs.edit()
                .remove(PREFIX_CONTACT + normKey)
                .remove(PREFIX_CONTACT + contactKey.trim())
                .apply()
        } else {
            contactAvatarsMap[normKey] = optionId
            prefs.edit().putString(PREFIX_CONTACT + normKey, optionId).apply()
        }
    }
}

@Composable
fun ComicAvatarBadge(
    option: ComicAvatarOption,
    modifier: Modifier = Modifier
) {
    val outline = Color(0xFF222222)
    Box(
        modifier = modifier
            .size(36.dp)
            .clip(CircleShape)
            .background(option.bgColor),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val cx = w * 0.5f
            val cy = h * 0.53f
            val r = w * 0.27f
            val strokeThin = 1.4.dp.toPx()
            val strokeRing = 2.dp.toPx()

            drawCircle(
                color = option.borderColor,
                radius = w * 0.46f,
                center = Offset(w * 0.5f, h * 0.5f),
                style = Stroke(width = strokeRing)
            )

            when (option.kind) {
                ComicAvatarOption.Kind.KID_CAP -> {
                    drawCircle(color = option.primaryColor, radius = r, center = Offset(cx, cy))
                    drawCircle(color = outline, radius = r, center = Offset(cx, cy), style = Stroke(width = strokeThin))
                    drawArc(option.secondaryColor, 180f, 180f, true, Offset(cx - r * 1.02f, cy - r * 1.06f), Size(r * 2.04f, r * 1.2f))
                    drawArc(outline, 180f, 180f, true, Offset(cx - r * 1.02f, cy - r * 1.06f), Size(r * 2.04f, r * 1.2f), style = Stroke(width = strokeThin))
                    drawCircle(Color(0xFFFFCA28), r * 0.25f, Offset(cx, cy - r * 1.15f))
                    drawFaceDetails(cx, cy, r, outline, glasses = false)
                }
                ComicAvatarOption.Kind.KID_PIGTAILS -> {
                    drawCircle(option.secondaryColor, r * 0.42f, Offset(cx - r * 1.05f, cy - r * 0.1f))
                    drawCircle(option.secondaryColor, r * 0.42f, Offset(cx + r * 1.05f, cy - r * 0.1f))
                    drawCircle(color = option.primaryColor, radius = r, center = Offset(cx, cy))
                    drawCircle(color = outline, radius = r, center = Offset(cx, cy), style = Stroke(width = strokeThin))
                    drawArc(option.secondaryColor, 190f, 160f, true, Offset(cx - r, cy - r * 1.02f), Size(r * 2f, r * 1.0f))
                    drawFaceDetails(cx, cy, r, outline, glasses = false)
                }
                ComicAvatarOption.Kind.KID_CURLS -> {
                    for (dx in listOf(-0.85f, -0.45f, 0f, 0.45f, 0.85f)) {
                        drawCircle(option.secondaryColor, r * 0.36f, Offset(cx + r * dx, cy - r * 0.72f))
                    }
                    drawCircle(color = option.primaryColor, radius = r, center = Offset(cx, cy))
                    drawCircle(color = outline, radius = r, center = Offset(cx, cy), style = Stroke(width = strokeThin))
                    drawFaceDetails(cx, cy, r, outline, glasses = false)
                }
                ComicAvatarOption.Kind.TEEN_COOL -> {
                    drawArc(option.secondaryColor, 180f, 180f, true, Offset(cx - r * 1.05f, cy - r * 1.08f), Size(r * 2.1f, r * 1.15f))
                    drawLine(outline, Offset(cx - r * 0.3f, cy - r * 0.55f), Offset(cx + r * 1.25f, cy - r * 0.48f), strokeWidth = 3.dp.toPx())
                    drawCircle(color = option.primaryColor, radius = r, center = Offset(cx, cy))
                    drawCircle(color = outline, radius = r, center = Offset(cx, cy), style = Stroke(width = strokeThin))
                    drawFaceDetails(cx, cy, r, outline, glasses = false)
                }
                ComicAvatarOption.Kind.ADULT_WOMAN -> {
                    drawCircle(option.secondaryColor, r * 1.12f, Offset(cx, cy - r * 0.1f))
                    drawCircle(color = option.primaryColor, radius = r, center = Offset(cx, cy))
                    drawCircle(color = outline, radius = r, center = Offset(cx, cy), style = Stroke(width = strokeThin))
                    drawArc(option.secondaryColor, 180f, 180f, true, Offset(cx - r * 1.02f, cy - r * 1.05f), Size(r * 2.04f, r * 1.15f))
                    drawFaceDetails(cx, cy, r, outline, glasses = false)
                }
                ComicAvatarOption.Kind.ADULT_MAN -> {
                    drawCircle(color = option.primaryColor, radius = r, center = Offset(cx, cy))
                    drawCircle(color = outline, radius = r, center = Offset(cx, cy), style = Stroke(width = strokeThin))
                    drawArc(option.secondaryColor, 190f, 160f, true, Offset(cx - r, cy - r * 1.02f), Size(r * 2f, r * 0.9f))
                    drawFaceDetails(cx, cy, r, outline, glasses = false)
                }
                ComicAvatarOption.Kind.SENIOR_GRANDMA -> {
                    val greyHairLight = Color(0xFFB0BEC5)
                    val greyHairMid = Color(0xFF8D99A6)
                    val greyHairDark = Color(0xFF6C7A89)
                    // Hochgesteckter Dutt oben mittig
                    drawCircle(color = greyHairMid, radius = r * 0.44f, center = Offset(cx, cy - r * 1.15f))
                    drawCircle(color = outline, radius = r * 0.44f, center = Offset(cx, cy - r * 1.15f), style = Stroke(width = strokeThin))
                    // Graue Haarkrone und seitliche Haarsträhnen
                    drawArc(
                        color = greyHairLight,
                        startAngle = 165f,
                        sweepAngle = 210f,
                        useCenter = true,
                        topLeft = Offset(cx - r * 1.14f, cy - r * 1.12f),
                        size = Size(r * 2.28f, r * 1.45f)
                    )
                    drawArc(
                        color = outline,
                        startAngle = 165f,
                        sweepAngle = 210f,
                        useCenter = true,
                        topLeft = Offset(cx - r * 1.14f, cy - r * 1.12f),
                        size = Size(r * 2.28f, r * 1.45f),
                        style = Stroke(width = strokeThin)
                    )
                    drawCircle(color = option.primaryColor, radius = r, center = Offset(cx, cy))
                    drawCircle(color = outline, radius = r, center = Offset(cx, cy), style = Stroke(width = strokeThin))
                    // Grauer Ponybogen oben auf der Stirn
                    drawArc(
                        color = greyHairDark,
                        startAngle = 185f,
                        sweepAngle = 170f,
                        useCenter = true,
                        topLeft = Offset(cx - r * 0.96f, cy - r * 1.02f),
                        size = Size(r * 1.92f, r * 0.85f)
                    )
                    drawArc(
                        color = outline,
                        startAngle = 185f,
                        sweepAngle = 170f,
                        useCenter = true,
                        topLeft = Offset(cx - r * 0.96f, cy - r * 1.02f),
                        size = Size(r * 1.92f, r * 0.85f),
                        style = Stroke(width = strokeThin)
                    )
                    // Seitliche graue Haarsträhnen neben dem Gesicht
                    for (side in listOf(-1f, 1f)) {
                        drawCircle(color = greyHairMid, radius = r * 0.24f, center = Offset(cx + side * r * 0.95f, cy - r * 0.05f))
                        drawCircle(color = outline, radius = r * 0.24f, center = Offset(cx + side * r * 0.95f, cy - r * 0.05f), style = Stroke(width = strokeThin))
                    }
                    drawFaceDetails(cx, cy, r, outline, glasses = true)
                }
                ComicAvatarOption.Kind.SENIOR_GRANDPA -> {
                    val opaHair = Color(0xFF90A4AE)
                    // Opa hat wenig Haare: Glatze oben, nur schmale graue Haarbüschel seitlich über den Ohren
                    drawCircle(color = option.primaryColor, radius = r, center = Offset(cx, cy))
                    drawCircle(color = outline, radius = r, center = Offset(cx, cy), style = Stroke(width = strokeThin))
                    for (side in listOf(-1f, 1f)) {
                        drawOval(
                            color = opaHair,
                            topLeft = Offset(cx + side * r * 0.86f - r * 0.16f, cy - r * 0.34f),
                            size = Size(r * 0.32f, r * 0.56f)
                        )
                        drawOval(
                            color = outline,
                            topLeft = Offset(cx + side * r * 0.86f - r * 0.16f, cy - r * 0.34f),
                            size = Size(r * 0.32f, r * 0.56f),
                            style = Stroke(width = strokeThin)
                        )
                    }
                    drawFaceDetails(cx, cy, r, outline, glasses = true)
                }
                ComicAvatarOption.Kind.FOX -> {
                    // Pointy ears
                    val leftEar = Path().apply {
                        moveTo(cx - r * 0.9f, cy - r * 0.3f)
                        lineTo(cx - r * 1.05f, cy - r * 1.35f)
                        lineTo(cx - r * 0.2f, cy - r * 0.85f)
                        close()
                    }
                    val rightEar = Path().apply {
                        moveTo(cx + r * 0.9f, cy - r * 0.3f)
                        lineTo(cx + r * 1.05f, cy - r * 1.35f)
                        lineTo(cx + r * 0.2f, cy - r * 0.85f)
                        close()
                    }
                    drawPath(leftEar, option.primaryColor)
                    drawPath(leftEar, outline, style = Stroke(width = strokeThin))
                    drawPath(rightEar, option.primaryColor)
                    drawPath(rightEar, outline, style = Stroke(width = strokeThin))
                    drawCircle(option.primaryColor, r, Offset(cx, cy))
                    drawCircle(outline, r, Offset(cx, cy), style = Stroke(width = strokeThin))
                    drawAnimalEyesAndNose(cx, cy, r, outline, noseColor = outline)
                }
                ComicAvatarOption.Kind.CAT -> {
                    val leftEar = Path().apply {
                        moveTo(cx - r * 0.85f, cy - r * 0.35f)
                        lineTo(cx - r * 0.95f, cy - r * 1.25f)
                        lineTo(cx - r * 0.15f, cy - r * 0.85f)
                        close()
                    }
                    val rightEar = Path().apply {
                        moveTo(cx + r * 0.85f, cy - r * 0.35f)
                        lineTo(cx + r * 0.95f, cy - r * 1.25f)
                        lineTo(cx + r * 0.15f, cy - r * 0.85f)
                        close()
                    }
                    drawPath(leftEar, option.primaryColor)
                    drawPath(leftEar, outline, style = Stroke(width = strokeThin))
                    drawPath(rightEar, option.primaryColor)
                    drawPath(rightEar, outline, style = Stroke(width = strokeThin))
                    drawCircle(option.primaryColor, r, Offset(cx, cy))
                    drawCircle(outline, r, Offset(cx, cy), style = Stroke(width = strokeThin))
                    drawAnimalEyesAndNose(cx, cy, r, outline, noseColor = option.secondaryColor)
                    drawLine(outline, Offset(cx - r * 1.15f, cy + r * 0.1f), Offset(cx - r * 0.55f, cy + r * 0.15f), strokeWidth = 1.1.dp.toPx())
                    drawLine(outline, Offset(cx + r * 0.55f, cy + r * 0.15f), Offset(cx + r * 1.15f, cy + r * 0.1f), strokeWidth = 1.1.dp.toPx())
                }
                ComicAvatarOption.Kind.DOG -> {
                    drawOval(option.secondaryColor, Offset(cx - r * 1.22f, cy - r * 0.45f), Size(r * 0.55f, r * 1.1f))
                    drawOval(option.secondaryColor, Offset(cx + r * 0.67f, cy - r * 0.45f), Size(r * 0.55f, r * 1.1f))
                    drawCircle(option.primaryColor, r, Offset(cx, cy))
                    drawCircle(outline, r, Offset(cx, cy), style = Stroke(width = strokeThin))
                    drawAnimalEyesAndNose(cx, cy, r, outline, noseColor = outline)
                }
                ComicAvatarOption.Kind.BEAR -> {
                    drawCircle(option.secondaryColor, r * 0.38f, Offset(cx - r * 0.82f, cy - r * 0.82f))
                    drawCircle(outline, r * 0.38f, Offset(cx - r * 0.82f, cy - r * 0.82f), style = Stroke(width = strokeThin))
                    drawCircle(option.secondaryColor, r * 0.38f, Offset(cx + r * 0.82f, cy - r * 0.82f))
                    drawCircle(outline, r * 0.38f, Offset(cx + r * 0.82f, cy - r * 0.82f), style = Stroke(width = strokeThin))
                    drawCircle(option.primaryColor, r, Offset(cx, cy))
                    drawCircle(outline, r, Offset(cx, cy), style = Stroke(width = strokeThin))
                    drawAnimalEyesAndNose(cx, cy, r, outline, noseColor = outline)
                }
                ComicAvatarOption.Kind.RABBIT -> {
                    drawOval(option.primaryColor, Offset(cx - r * 0.68f, cy - r * 1.55f), Size(r * 0.46f, r * 1.05f))
                    drawOval(outline, Offset(cx - r * 0.68f, cy - r * 1.55f), Size(r * 0.46f, r * 1.05f), style = Stroke(width = strokeThin))
                    drawOval(option.primaryColor, Offset(cx + r * 0.22f, cy - r * 1.55f), Size(r * 0.46f, r * 1.05f))
                    drawOval(outline, Offset(cx + r * 0.22f, cy - r * 1.55f), Size(r * 0.46f, r * 1.05f), style = Stroke(width = strokeThin))
                    drawCircle(option.primaryColor, r, Offset(cx, cy))
                    drawCircle(outline, r, Offset(cx, cy), style = Stroke(width = strokeThin))
                    drawAnimalEyesAndNose(cx, cy, r, outline, noseColor = option.secondaryColor)
                }
                ComicAvatarOption.Kind.OWL -> {
                    drawCircle(option.primaryColor, r * 1.05f, Offset(cx, cy))
                    drawCircle(outline, r * 1.05f, Offset(cx, cy), style = Stroke(width = strokeThin))
                    drawCircle(Color.White, r * 0.34f, Offset(cx - r * 0.36f, cy - r * 0.1f))
                    drawCircle(Color.White, r * 0.34f, Offset(cx + r * 0.36f, cy - r * 0.1f))
                    drawCircle(outline, r * 0.15f, Offset(cx - r * 0.36f, cy - r * 0.1f))
                    drawCircle(outline, r * 0.15f, Offset(cx + r * 0.36f, cy - r * 0.1f))
                    val beak = Path().apply {
                        moveTo(cx - r * 0.18f, cy + r * 0.12f)
                        lineTo(cx + r * 0.18f, cy + r * 0.12f)
                        lineTo(cx, cy + r * 0.45f)
                        close()
                    }
                    drawPath(beak, option.secondaryColor)
                }
                ComicAvatarOption.Kind.GROUP_HOUSE -> {
                    val roof = Path().apply {
                        moveTo(cx - r * 1.15f, cy - r * 0.05f)
                        lineTo(cx, cy - r * 1.05f)
                        lineTo(cx + r * 1.15f, cy - r * 0.05f)
                        close()
                    }
                    drawRect(
                        color = option.primaryColor,
                        topLeft = Offset(cx - r * 0.85f, cy - r * 0.05f),
                        size = Size(r * 1.7f, r * 1.15f)
                    )
                    drawRect(
                        color = outline,
                        topLeft = Offset(cx - r * 0.85f, cy - r * 0.05f),
                        size = Size(r * 1.7f, r * 1.15f),
                        style = Stroke(width = strokeThin)
                    )
                    drawPath(roof, option.secondaryColor)
                    drawPath(roof, outline, style = Stroke(width = strokeThin))
                    drawRect(
                        color = Color(0xFFFFFFFF),
                        topLeft = Offset(cx - r * 0.22f, cy + r * 0.35f),
                        size = Size(r * 0.44f, r * 0.75f)
                    )
                    drawRect(
                        color = outline,
                        topLeft = Offset(cx - r * 0.22f, cy + r * 0.35f),
                        size = Size(r * 0.44f, r * 0.75f),
                        style = Stroke(width = strokeThin)
                    )
                }
                ComicAvatarOption.Kind.GROUP_CITY -> {
                    drawRect(
                        color = option.secondaryColor,
                        topLeft = Offset(cx - r * 1.05f, cy - r * 0.45f),
                        size = Size(r * 0.65f, r * 1.55f)
                    )
                    drawRect(
                        color = outline,
                        topLeft = Offset(cx - r * 1.05f, cy - r * 0.45f),
                        size = Size(r * 0.65f, r * 1.55f),
                        style = Stroke(width = strokeThin)
                    )
                    drawRect(
                        color = option.primaryColor,
                        topLeft = Offset(cx - r * 0.32f, cy - r * 0.95f),
                        size = Size(r * 0.72f, r * 2.05f)
                    )
                    drawRect(
                        color = outline,
                        topLeft = Offset(cx - r * 0.32f, cy - r * 0.95f),
                        size = Size(r * 0.72f, r * 2.05f),
                        style = Stroke(width = strokeThin)
                    )
                    drawRect(
                        color = Color(0xFF78909C),
                        topLeft = Offset(cx + r * 0.46f, cy - r * 0.2f),
                        size = Size(r * 0.6f, r * 1.3f)
                    )
                    drawRect(
                        color = outline,
                        topLeft = Offset(cx + r * 0.46f, cy - r * 0.2f),
                        size = Size(r * 0.6f, r * 1.3f),
                        style = Stroke(width = strokeThin)
                    )
                }
                ComicAvatarOption.Kind.GROUP_TENT -> {
                    val tent = Path().apply {
                        moveTo(cx, cy - r * 1.05f)
                        lineTo(cx - r * 1.15f, cy + r * 1.05f)
                        lineTo(cx + r * 1.15f, cy + r * 1.05f)
                        close()
                    }
                    val door = Path().apply {
                        moveTo(cx, cy + r * 0.1f)
                        lineTo(cx - r * 0.38f, cy + r * 1.05f)
                        lineTo(cx + r * 0.38f, cy + r * 1.05f)
                        close()
                    }
                    drawPath(tent, option.primaryColor)
                    drawPath(tent, outline, style = Stroke(width = strokeThin))
                    drawPath(door, option.secondaryColor)
                    drawPath(door, outline, style = Stroke(width = strokeThin))
                }
                ComicAvatarOption.Kind.GROUP_MOUNTAIN -> {
                    val peak = Path().apply {
                        moveTo(cx, cy - r * 1.05f)
                        lineTo(cx - r * 1.15f, cy + r * 1.05f)
                        lineTo(cx + r * 1.15f, cy + r * 1.05f)
                        close()
                    }
                    val snow = Path().apply {
                        moveTo(cx, cy - r * 1.05f)
                        lineTo(cx - r * 0.42f, cy - r * 0.28f)
                        lineTo(cx + r * 0.42f, cy - r * 0.28f)
                        close()
                    }
                    drawPath(peak, option.primaryColor)
                    drawPath(peak, outline, style = Stroke(width = strokeThin))
                    drawPath(snow, option.secondaryColor)
                    drawPath(snow, outline, style = Stroke(width = strokeThin))
                }
                ComicAvatarOption.Kind.GROUP_CAMPFIRE -> {
                    drawOval(
                        color = Color(0xFF6D4C41),
                        topLeft = Offset(cx - r * 0.9f, cy + r * 0.65f),
                        size = Size(r * 1.8f, r * 0.36f)
                    )
                    val flame = Path().apply {
                        moveTo(cx, cy - r * 1.05f)
                        lineTo(cx + r * 0.68f, cy + r * 0.2f)
                        lineTo(cx + r * 0.32f, cy + r * 0.72f)
                        lineTo(cx - r * 0.32f, cy + r * 0.72f)
                        lineTo(cx - r * 0.68f, cy + r * 0.2f)
                        close()
                    }
                    drawPath(flame, option.primaryColor)
                    drawPath(flame, outline, style = Stroke(width = strokeThin))
                    drawCircle(option.secondaryColor, r * 0.28f, Offset(cx, cy + r * 0.35f))
                }
                ComicAvatarOption.Kind.GROUP_CASTLE -> {
                    // Burg mit Mittelbau, Türmen und Zinnen
                    drawRect(
                        color = option.primaryColor,
                        topLeft = Offset(cx - r * 0.72f, cy - r * 0.25f),
                        size = Size(r * 1.44f, r * 1.35f)
                    )
                    drawRect(
                        color = outline,
                        topLeft = Offset(cx - r * 0.72f, cy - r * 0.25f),
                        size = Size(r * 1.44f, r * 1.35f),
                        style = Stroke(width = strokeThin)
                    )
                    for (tx in listOf(-0.92f, 0.52f)) {
                        drawRect(
                            color = option.primaryColor,
                            topLeft = Offset(cx + r * tx, cy - r * 0.75f),
                            size = Size(r * 0.40f, r * 1.85f)
                        )
                        val roof = Path().apply {
                            moveTo(cx + r * (tx - 0.08f), cy - r * 0.75f)
                            lineTo(cx + r * (tx + 0.20f), cy - r * 1.18f)
                            lineTo(cx + r * (tx + 0.48f), cy - r * 0.75f)
                            close()
                        }
                        drawPath(roof, option.secondaryColor)
                        drawPath(roof, outline, style = Stroke(width = strokeThin))
                        drawRect(
                            color = outline,
                            topLeft = Offset(cx + r * tx, cy - r * 0.75f),
                            size = Size(r * 0.40f, r * 1.85f),
                            style = Stroke(width = strokeThin)
                        )
                    }
                    // Burgtor
                    val gate = Path().apply {
                        moveTo(cx - r * 0.24f, cy + r * 1.10f)
                        lineTo(cx - r * 0.24f, cy + r * 0.45f)
                        lineTo(cx + r * 0.24f, cy + r * 0.45f)
                        lineTo(cx + r * 0.24f, cy + r * 1.10f)
                        close()
                    }
                    drawPath(gate, Color(0xFF5D4037))
                    drawPath(gate, outline, style = Stroke(width = strokeThin))
                }
                ComicAvatarOption.Kind.GROUP_LIGHTHOUSE -> {
                    // Leuchtturm mit rotem Dach, Lichtkegel und Wellen
                    val tower = Path().apply {
                        moveTo(cx - r * 0.42f, cy + r * 0.75f)
                        lineTo(cx - r * 0.24f, cy - r * 0.75f)
                        lineTo(cx + r * 0.24f, cy - r * 0.75f)
                        lineTo(cx + r * 0.42f, cy + r * 0.75f)
                        close()
                    }
                    drawPath(tower, Color.White)
                    drawRect(
                        color = option.primaryColor,
                        topLeft = Offset(cx - r * 0.30f, cy - r * 0.25f),
                        size = Size(r * 0.60f, r * 0.35f)
                    )
                    drawPath(tower, outline, style = Stroke(width = strokeThin))
                    val cap = Path().apply {
                        moveTo(cx - r * 0.34f, cy - r * 0.75f)
                        lineTo(cx, cy - r * 1.18f)
                        lineTo(cx + r * 0.34f, cy - r * 0.75f)
                        close()
                    }
                    drawPath(cap, option.primaryColor)
                    drawPath(cap, outline, style = Stroke(width = strokeThin))
                    drawCircle(option.secondaryColor, r * 0.14f, Offset(cx, cy - r * 0.55f))
                    drawOval(
                        color = Color(0xFF4FC3F7),
                        topLeft = Offset(cx - r * 1.15f, cy + r * 0.68f),
                        size = Size(r * 2.30f, r * 0.34f)
                    )
                }
                ComicAvatarOption.Kind.GROUP_WINDMILL -> {
                    // Windmühle mit Flügelkreuz und Wiese
                    val body = Path().apply {
                        moveTo(cx - r * 0.48f, cy + r * 0.85f)
                        lineTo(cx - r * 0.28f, cy - r * 0.45f)
                        lineTo(cx + r * 0.28f, cy - r * 0.45f)
                        lineTo(cx + r * 0.48f, cy + r * 0.85f)
                        close()
                    }
                    drawPath(body, option.primaryColor)
                    drawPath(body, outline, style = Stroke(width = strokeThin))
                    val roof = Path().apply {
                        moveTo(cx - r * 0.34f, cy - r * 0.45f)
                        lineTo(cx, cy - r * 0.85f)
                        lineTo(cx + r * 0.34f, cy - r * 0.45f)
                        close()
                    }
                    drawPath(roof, option.secondaryColor)
                    drawPath(roof, outline, style = Stroke(width = strokeThin))
                    val hubX = cx
                    val hubY = cy - r * 0.25f
                    drawLine(outline, Offset(hubX - r * 0.85f, hubY - r * 0.65f), Offset(hubX + r * 0.85f, hubY + r * 0.65f), strokeWidth = strokeRing)
                    drawLine(outline, Offset(hubX - r * 0.85f, hubY + r * 0.65f), Offset(hubX + r * 0.85f, hubY - r * 0.65f), strokeWidth = strokeRing)
                    drawCircle(option.secondaryColor, r * 0.14f, Offset(hubX, hubY))
                    drawOval(
                        color = Color(0xFF81C784),
                        topLeft = Offset(cx - r * 1.15f, cy + r * 0.72f),
                        size = Size(r * 2.30f, r * 0.30f)
                    )
                }
                ComicAvatarOption.Kind.GROUP_FOREST -> {
                    // Waldlandschaft mit mehreren Nadelbäumen
                    for ((tx, scale) in listOf(-0.62f to 0.85f, 0.0f to 1.08f, 0.62f to 0.88f)) {
                        val baseX = cx + r * tx
                        val topY = cy - r * (0.95f * scale)
                        val botY = cy + r * 0.62f
                        drawRect(
                            color = Color(0xFF6D4C41),
                            topLeft = Offset(baseX - r * 0.11f * scale, botY - r * 0.18f),
                            size = Size(r * 0.22f * scale, r * 0.32f)
                        )
                        val tree = Path().apply {
                            moveTo(baseX, topY)
                            lineTo(baseX - r * 0.55f * scale, botY - r * 0.12f)
                            lineTo(baseX + r * 0.55f * scale, botY - r * 0.12f)
                            close()
                        }
                        drawPath(tree, if (tx == 0f) option.secondaryColor else option.primaryColor)
                        drawPath(tree, outline, style = Stroke(width = strokeThin))
                    }
                    drawOval(
                        color = Color(0xFFA5D6A7),
                        topLeft = Offset(cx - r * 1.15f, cy + r * 0.68f),
                        size = Size(r * 2.30f, r * 0.32f)
                    )
                }
                ComicAvatarOption.Kind.GROUP_LAKE -> {
                    // See mit Uferhügel, Berg im Hintergrund und Wasserfläche
                    val hill = Path().apply {
                        moveTo(cx - r * 1.15f, cy + r * 0.25f)
                        lineTo(cx - r * 0.30f, cy - r * 0.75f)
                        lineTo(cx + r * 0.55f, cy + r * 0.25f)
                        close()
                    }
                    drawPath(hill, Color(0xFF90A4AE))
                    drawPath(hill, outline, style = Stroke(width = strokeThin))
                    drawOval(
                        color = option.secondaryColor,
                        topLeft = Offset(cx - r * 1.15f, cy + r * 0.05f),
                        size = Size(r * 2.30f, r * 0.55f)
                    )
                    drawOval(
                        color = option.primaryColor,
                        topLeft = Offset(cx - r * 1.15f, cy + r * 0.28f),
                        size = Size(r * 2.30f, r * 0.72f)
                    )
                    drawLine(
                        color = Color.White,
                        start = Offset(cx - r * 0.55f, cy + r * 0.62f),
                        end = Offset(cx + r * 0.45f, cy + r * 0.62f),
                        strokeWidth = strokeThin
                    )
                }
                ComicAvatarOption.Kind.CONTACT_CAR -> {
                    drawOval(
                        color = Color(0x26000000),
                        topLeft = Offset(cx - r * 1.12f, cy + r * 0.72f),
                        size = Size(r * 2.24f, r * 0.24f)
                    )
                    val cabin = Path().apply {
                        moveTo(cx - r * 0.72f, cy - r * 0.14f)
                        lineTo(cx - r * 0.42f, cy - r * 0.76f)
                        lineTo(cx + r * 0.38f, cy - r * 0.76f)
                        lineTo(cx + r * 0.72f, cy - r * 0.14f)
                        close()
                    }
                    drawPath(cabin, option.primaryColor)
                    drawPath(cabin, outline, style = Stroke(width = strokeThin))
                    val windowGlass = Path().apply {
                        moveTo(cx - r * 0.56f, cy - r * 0.20f)
                        lineTo(cx - r * 0.34f, cy - r * 0.64f)
                        lineTo(cx + r * 0.30f, cy - r * 0.64f)
                        lineTo(cx + r * 0.55f, cy - r * 0.20f)
                        close()
                    }
                    drawPath(windowGlass, Color(0xFFE3F2FD))
                    drawPath(windowGlass, outline, style = Stroke(width = strokeThin * 0.85f))
                    drawLine(
                        color = outline,
                        start = Offset(cx - r * 0.04f, cy - r * 0.64f),
                        end = Offset(cx - r * 0.04f, cy - r * 0.20f),
                        strokeWidth = strokeThin
                    )
                    drawRoundRect(
                        color = option.primaryColor,
                        topLeft = Offset(cx - r * 1.18f, cy - r * 0.18f),
                        size = Size(r * 2.36f, r * 0.72f),
                        cornerRadius = CornerRadius(r * 0.24f, r * 0.24f)
                    )
                    drawLine(
                        color = Color.White.copy(alpha = 0.55f),
                        start = Offset(cx - r * 0.90f, cy - r * 0.04f),
                        end = Offset(cx + r * 0.85f, cy - r * 0.04f),
                        strokeWidth = strokeThin
                    )
                    drawRoundRect(
                        color = outline,
                        topLeft = Offset(cx - r * 1.18f, cy - r * 0.18f),
                        size = Size(r * 2.36f, r * 0.72f),
                        cornerRadius = CornerRadius(r * 0.24f, r * 0.24f),
                        style = Stroke(width = strokeThin)
                    )
                    drawCircle(Color(0xFFFFEB3B), r * 0.12f, Offset(cx + r * 1.04f, cy + r * 0.12f))
                    drawCircle(Color(0xFFE53935), r * 0.10f, Offset(cx - r * 1.05f, cy + r * 0.12f))
                    for (wx in listOf(-0.64f, 0.64f)) {
                        drawCircle(Color(0xFF263238), r * 0.33f, Offset(cx + r * wx, cy + r * 0.56f))
                        drawCircle(outline, r * 0.33f, Offset(cx + r * wx, cy + r * 0.56f), style = Stroke(width = strokeThin))
                        drawCircle(Color(0xFFCFD8DC), r * 0.15f, Offset(cx + r * wx, cy + r * 0.56f))
                        drawCircle(outline, r * 0.06f, Offset(cx + r * wx, cy + r * 0.56f))
                    }
                }
                ComicAvatarOption.Kind.CONTACT_TRUCK -> {
                    drawOval(
                        color = Color(0x26000000),
                        topLeft = Offset(cx - r * 1.16f, cy + r * 0.72f),
                        size = Size(r * 2.32f, r * 0.24f)
                    )
                    drawRoundRect(
                        color = option.primaryColor,
                        topLeft = Offset(cx - r * 1.18f, cy - r * 0.78f),
                        size = Size(r * 1.44f, r * 1.24f),
                        cornerRadius = CornerRadius(r * 0.14f, r * 0.14f)
                    )
                    drawLine(
                        color = Color.White.copy(alpha = 0.45f),
                        start = Offset(cx - r * 1.04f, cy - r * 0.62f),
                        end = Offset(cx + r * 0.12f, cy - r * 0.62f),
                        strokeWidth = strokeThin
                    )
                    drawRoundRect(
                        color = outline,
                        topLeft = Offset(cx - r * 1.18f, cy - r * 0.78f),
                        size = Size(r * 1.44f, r * 1.24f),
                        cornerRadius = CornerRadius(r * 0.14f, r * 0.14f),
                        style = Stroke(width = strokeThin)
                    )
                    drawRoundRect(
                        color = option.secondaryColor,
                        topLeft = Offset(cx + r * 0.28f, cy - r * 0.38f),
                        size = Size(r * 0.90f, r * 0.84f),
                        cornerRadius = CornerRadius(r * 0.16f, r * 0.16f)
                    )
                    drawRoundRect(
                        color = outline,
                        topLeft = Offset(cx + r * 0.28f, cy - r * 0.38f),
                        size = Size(r * 0.90f, r * 0.84f),
                        cornerRadius = CornerRadius(r * 0.16f, r * 0.16f),
                        style = Stroke(width = strokeThin)
                    )
                    drawRoundRect(
                        color = Color(0xFFE3F2FD),
                        topLeft = Offset(cx + r * 0.48f, cy - r * 0.24f),
                        size = Size(r * 0.54f, r * 0.36f),
                        cornerRadius = CornerRadius(r * 0.08f, r * 0.08f)
                    )
                    drawRoundRect(
                        color = outline,
                        topLeft = Offset(cx + r * 0.48f, cy - r * 0.24f),
                        size = Size(r * 0.54f, r * 0.36f),
                        cornerRadius = CornerRadius(r * 0.08f, r * 0.08f),
                        style = Stroke(width = strokeThin * 0.85f)
                    )
                    drawCircle(Color(0xFFFFF59D), r * 0.10f, Offset(cx + r * 1.08f, cy + r * 0.26f))
                    for (wx in listOf(-0.82f, -0.18f, 0.76f)) {
                        drawCircle(Color(0xFF263238), r * 0.30f, Offset(cx + r * wx, cy + r * 0.58f))
                        drawCircle(outline, r * 0.30f, Offset(cx + r * wx, cy + r * 0.58f), style = Stroke(width = strokeThin))
                        drawCircle(Color(0xFFCFD8DC), r * 0.13f, Offset(cx + r * wx, cy + r * 0.58f))
                    }
                }
                ComicAvatarOption.Kind.CONTACT_BIKE -> {
                    drawOval(
                        color = Color(0x26000000),
                        topLeft = Offset(cx - r * 1.12f, cy + r * 0.74f),
                        size = Size(r * 2.24f, r * 0.22f)
                    )
                    val wr = r * 0.44f
                    val wy = cy + r * 0.42f
                    val lx = cx - r * 0.70f
                    val rx = cx + r * 0.70f
                    for (wx in listOf(lx, rx)) {
                        drawCircle(Color.White, wr, Offset(wx, wy))
                        drawCircle(Color(0xFF37474F), wr, Offset(wx, wy), style = Stroke(width = strokeRing * 1.15f))
                        drawCircle(Color(0xFFB0BEC5), wr * 0.65f, Offset(wx, wy), style = Stroke(width = strokeThin * 0.8f))
                        drawCircle(outline, r * 0.09f, Offset(wx, wy))
                    }
                    val frame = Path().apply {
                        moveTo(lx, wy)
                        lineTo(cx - r * 0.10f, wy)
                        lineTo(cx + r * 0.26f, cy - r * 0.20f)
                        lineTo(cx - r * 0.36f, cy - r * 0.20f)
                        close()
                    }
                    drawPath(frame, option.primaryColor, style = Stroke(width = strokeRing))
                    drawLine(option.primaryColor, Offset(cx + r * 0.26f, cy - r * 0.20f), Offset(rx, wy), strokeWidth = strokeRing)
                    drawLine(option.primaryColor, Offset(cx + r * 0.26f, cy - r * 0.20f), Offset(cx + r * 0.16f, cy - r * 0.62f), strokeWidth = strokeRing)
                    drawLine(outline, Offset(cx + r * 0.16f, cy - r * 0.62f), Offset(cx + r * 0.48f, cy - r * 0.56f), strokeWidth = strokeRing)
                    drawLine(option.primaryColor, Offset(cx - r * 0.36f, cy - r * 0.20f), Offset(cx - r * 0.46f, cy - r * 0.54f), strokeWidth = strokeRing)
                    drawRoundRect(
                        color = option.secondaryColor,
                        topLeft = Offset(cx - r * 0.70f, cy - r * 0.64f),
                        size = Size(r * 0.46f, r * 0.18f),
                        cornerRadius = CornerRadius(r * 0.09f, r * 0.09f)
                    )
                    drawRoundRect(
                        color = outline,
                        topLeft = Offset(cx - r * 0.70f, cy - r * 0.64f),
                        size = Size(r * 0.46f, r * 0.18f),
                        cornerRadius = CornerRadius(r * 0.09f, r * 0.09f),
                        style = Stroke(width = strokeThin * 0.85f)
                    )
                }
                ComicAvatarOption.Kind.CONTACT_MAILBOX -> {
                    drawOval(
                        color = Color(0x26000000),
                        topLeft = Offset(cx - r * 0.62f, cy + r * 0.84f),
                        size = Size(r * 1.24f, r * 0.20f)
                    )
                    drawRect(
                        color = Color(0xFF78909C),
                        topLeft = Offset(cx - r * 0.13f, cy + r * 0.18f),
                        size = Size(r * 0.26f, r * 0.76f)
                    )
                    drawRect(
                        color = outline,
                        topLeft = Offset(cx - r * 0.13f, cy + r * 0.18f),
                        size = Size(r * 0.26f, r * 0.76f),
                        style = Stroke(width = strokeThin)
                    )
                    drawRoundRect(
                        color = option.primaryColor,
                        topLeft = Offset(cx - r * 0.94f, cy - r * 0.74f),
                        size = Size(r * 1.88f, r * 1.00f),
                        cornerRadius = CornerRadius(r * 0.46f, r * 0.46f)
                    )
                    drawLine(
                        color = Color.White.copy(alpha = 0.55f),
                        start = Offset(cx - r * 0.56f, cy - r * 0.56f),
                        end = Offset(cx + r * 0.42f, cy - r * 0.56f),
                        strokeWidth = strokeThin
                    )
                    drawRoundRect(
                        color = outline,
                        topLeft = Offset(cx - r * 0.94f, cy - r * 0.74f),
                        size = Size(r * 1.88f, r * 1.00f),
                        cornerRadius = CornerRadius(r * 0.46f, r * 0.46f),
                        style = Stroke(width = strokeThin)
                    )
                    drawRoundRect(
                        color = Color(0xFF0D47A1),
                        topLeft = Offset(cx - r * 0.66f, cy - r * 0.30f),
                        size = Size(r * 0.96f, r * 0.16f),
                        cornerRadius = CornerRadius(r * 0.06f, r * 0.06f)
                    )
                    drawRect(
                        color = Color.White,
                        topLeft = Offset(cx - r * 0.52f, cy - r * 0.22f),
                        size = Size(r * 0.68f, r * 0.34f)
                    )
                    drawRect(
                        color = outline,
                        topLeft = Offset(cx - r * 0.52f, cy - r * 0.22f),
                        size = Size(r * 0.68f, r * 0.34f),
                        style = Stroke(width = strokeThin * 0.85f)
                    )
                    drawLine(
                        color = outline,
                        start = Offset(cx + r * 0.58f, cy - r * 0.25f),
                        end = Offset(cx + r * 0.58f, cy - r * 0.92f),
                        strokeWidth = strokeThin
                    )
                    drawRect(
                        color = option.secondaryColor,
                        topLeft = Offset(cx + r * 0.58f, cy - r * 0.92f),
                        size = Size(r * 0.38f, r * 0.24f)
                    )
                    drawRect(
                        color = outline,
                        topLeft = Offset(cx + r * 0.58f, cy - r * 0.92f),
                        size = Size(r * 0.38f, r * 0.24f),
                        style = Stroke(width = strokeThin)
                    )
                }
            }
        }
    }
}

private fun DrawScope.drawFaceDetails(cx: Float, cy: Float, r: Float, outline: Color, glasses: Boolean) {
    drawCircle(Color(0xFFFF8A80).copy(alpha = 0.55f), r * 0.18f, Offset(cx - r * 0.5f, cy + r * 0.18f))
    drawCircle(Color(0xFFFF8A80).copy(alpha = 0.55f), r * 0.18f, Offset(cx + r * 0.5f, cy + r * 0.18f))
    val eyeX = r * 0.35f
    val eyeY = -r * 0.04f
    drawCircle(Color.White, r * 0.2f, Offset(cx - eyeX, cy + eyeY))
    drawCircle(Color.White, r * 0.2f, Offset(cx + eyeX, cy + eyeY))
    drawCircle(outline, r * 0.11f, Offset(cx - eyeX, cy + eyeY))
    drawCircle(outline, r * 0.11f, Offset(cx + eyeX, cy + eyeY))
    if (glasses) {
        drawCircle(outline, r * 0.28f, Offset(cx - eyeX, cy + eyeY), style = Stroke(width = 1.2.dp.toPx()))
        drawCircle(outline, r * 0.28f, Offset(cx + eyeX, cy + eyeY), style = Stroke(width = 1.2.dp.toPx()))
        drawLine(outline, Offset(cx - eyeX + r * 0.28f, cy + eyeY), Offset(cx + eyeX - r * 0.28f, cy + eyeY), strokeWidth = 1.2.dp.toPx())
    }
    drawArc(
        color = outline,
        startAngle = 15f,
        sweepAngle = 150f,
        useCenter = false,
        topLeft = Offset(cx - r * 0.4f, cy + r * 0.14f),
        size = Size(r * 0.8f, r * 0.48f),
        style = Stroke(width = 1.4.dp.toPx())
    )
}

private fun DrawScope.drawAnimalEyesAndNose(cx: Float, cy: Float, r: Float, outline: Color, noseColor: Color) {
    val eyeX = r * 0.35f
    val eyeY = -r * 0.1f
    drawCircle(Color.White, r * 0.2f, Offset(cx - eyeX, cy + eyeY))
    drawCircle(Color.White, r * 0.2f, Offset(cx + eyeX, cy + eyeY))
    drawCircle(outline, r * 0.11f, Offset(cx - eyeX, cy + eyeY))
    drawCircle(outline, r * 0.11f, Offset(cx + eyeX, cy + eyeY))
    drawCircle(noseColor, r * 0.16f, Offset(cx, cy + r * 0.15f))
    drawArc(
        color = outline,
        startAngle = 15f,
        sweepAngle = 150f,
        useCenter = false,
        topLeft = Offset(cx - r * 0.35f, cy + r * 0.2f),
        size = Size(r * 0.7f, r * 0.4f),
        style = Stroke(width = 1.3.dp.toPx())
    )
}

@Composable
fun ComicSenderAvatar(
    senderKey: String,
    fallbackName: String = senderKey,
    isGroup: Boolean = false,
    isSelf: Boolean = false,
    theme: ChatTheme = ChatThemeManager.current,
    modifier: Modifier = Modifier
) {
    if (theme == ChatTheme.CLASSIC) return
    val option = if (isSelf) {
        AvatarSelectionManager.getSelfAvatar()
    } else {
        AvatarSelectionManager.getContactAvatar(
            contactKey = senderKey,
            fallbackName = fallbackName,
            isGroup = isGroup
        )
    }
    ComicAvatarBadge(option = option, modifier = modifier)
}

@Composable
fun AvatarPickerRow(
    selectedOption: ComicAvatarOption?,
    allowAutoDefault: Boolean = false,
    // true = kein Avatar fest gewählt; dann ist die Kachel „Automatisch“ markiert
    isAutoSelected: Boolean = false,
    includeContactExtras: Boolean = false,
    onSelectOption: (ComicAvatarOption?) -> Unit,
    modifier: Modifier = Modifier
) {
    val pickerOptions = remember(includeContactExtras) {
        val basePeopleAndAnimals = ComicAvatarOption.entries.filterNot {
            it in ComicAvatarOption.groupOptions || it in ComicAvatarOption.contactExtraOptions
        }
        if (includeContactExtras) basePeopleAndAnimals + ComicAvatarOption.contactExtraOptions else basePeopleAndAnimals
    }
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (allowAutoDefault) {
            item(key = "auto") {
                Surface(
                    onClick = { onSelectOption(null) },
                    shape = RoundedCornerShape(10.dp),
                    color = if (isAutoSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                    border = BorderStroke(
                        width = if (isAutoSelected) 2.dp else 1.dp,
                        color = if (isAutoSelected) MaterialTheme.colorScheme.primary else Color(0xFFBDBDBD)
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Box(modifier = Modifier.size(34.dp), contentAlignment = Alignment.Center) {
                            Text("A", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        }
                        Text(
                            text = tr("Automatisch"),
                            fontSize = 10.sp,
                            fontWeight = if (isAutoSelected) FontWeight.Bold else FontWeight.Normal,
                            maxLines = 1
                        )
                    }
                }
            }
        }
        items(pickerOptions, key = { it.id }) { opt ->
            val isSelected = !isAutoSelected && selectedOption?.id == opt.id
            Surface(
                onClick = { onSelectOption(opt) },
                shape = RoundedCornerShape(10.dp),
                color = if (isSelected) opt.bgColor.copy(alpha = 0.85f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                border = BorderStroke(
                    width = if (isSelected) 2.dp else 1.dp,
                    color = if (isSelected) opt.borderColor else Color(0xFFBDBDBD)
                )
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    ComicAvatarBadge(option = opt, modifier = Modifier.size(34.dp))
                    Text(
                        text = tr(opt.label),
                        fontSize = 10.sp,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                        maxLines = 1
                    )
                }
            }
        }
    }
}
