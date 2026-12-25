package dev.pfongkye.ideas.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.data.ExpenseCategoryEntity
import dev.pfongkye.ideas.expenses.BudgetStatus
import dev.pfongkye.ideas.expenses.CategorySlice
import dev.pfongkye.ideas.expenses.ChartData
import dev.pfongkye.ideas.expenses.DayPoint
import dev.pfongkye.ideas.expenses.Money
import dev.pfongkye.ideas.expenses.MonthBar
import dev.pfongkye.ideas.expenses.PricePoint
import dev.pfongkye.ideas.expenses.ProductBar
import dev.pfongkye.ideas.expenses.TopItem
import java.time.LocalDate
import java.time.format.TextStyle

@Composable
private fun sliceColor(slice: CategorySlice, categories: Map<Long, ExpenseCategoryEntity>): Color =
    slice.categoryId?.let { categories[it] }?.let { Color(it.color) } ?: MaterialTheme.colorScheme.outline

/** The overview at the top of the expenses home: category donut, budget progress, daily line, 6 month bars, top items. */
@Composable
fun ExpensesOverview(state: ExpensesState) {
    val categories = state.categories.associateBy { it.id }
    val slices = ChartData.categoryShares(state.byCategory)
    val limit = state.overall?.limit
    val today = LocalDate.now().toEpochDay()
    val points = ChartData.dailyCumulative(state.month, state.byDay, limit, today)
    val bars = ChartData.lastMonths(state.month, state.trend)
    val top = ChartData.topItems(state.expenses)
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(stringResource(R.string.expense_overview), style = MaterialTheme.typography.titleMedium)
            if (state.total <= 0L) {
                Text(stringResource(R.string.expense_overview_empty), style = MaterialTheme.typography.bodyMedium)
            } else {
                ChartSection(R.string.expense_chart_by_category) { CategoryDonut(slices, categories, state.currency) }
                state.overall?.let { ChartSection(R.string.expense_chart_budget) { MonthProgress(it, state.currency) } }
                ChartSection(R.string.expense_chart_daily) { DailyLine(points, state.currency) }
                if (top.isNotEmpty()) ChartSection(R.string.expense_chart_top) { TopItems(top, state.currency) }
            }
            if (bars.any { it.total > 0 }) {
                ChartSection(R.string.expense_chart_months) { MonthBars(bars, state.currency) }
            } else if (state.total > 0L) {
                Text(stringResource(R.string.expense_chart_months_empty), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
internal fun ChartSection(title: Int, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(title), style = MaterialTheme.typography.titleSmall)
        content()
    }
}

/** A ring of category shares with a legend of name, percent and amount. */
@Composable
internal fun CategoryDonut(slices: List<CategorySlice>, categories: Map<Long, ExpenseCategoryEntity>, currency: String) {
    val locale = appLocale()
    val names = slices.map { categoryName(it.categoryId?.let { id -> categories[id] }) }
    val summary = slices.indices.joinToString(", ") { i ->
        "${names[i]} ${Math.round(slices[i].fraction * 100)}% ${Money.format(slices[i].total, currency, locale)}"
    }
    val description = stringResource(R.string.expense_cd_donut, summary)
    val colors = slices.map { sliceColor(it, categories) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.size(120.dp).semantics { contentDescription = description }) {
            val stroke = size.minDimension * 0.22f
            val inset = stroke / 2
            var start = -90f
            slices.forEachIndexed { i, slice ->
                val sweep = slice.fraction * 360f
                val gap = if (slices.size > 1) 1.5f else 0f
                drawArc(
                    color = colors[i], startAngle = start, sweepAngle = (sweep - gap).coerceAtLeast(0.5f), useCenter = false,
                    topLeft = Offset(inset, inset), size = Size(size.width - stroke, size.height - stroke), style = Stroke(stroke),
                )
                start += sweep
            }
        }
        Column(Modifier.weight(1f).clearAndSetSemantics {}, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            slices.forEachIndexed { i, slice ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.size(10.dp).background(colors[i], CircleShape))
                    Text(names[i], style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    Text("${Math.round(slice.fraction * 100)}%", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

/** The month budget bar: filled to the percent spent (up to 100), with a marker at the warning percent. */
@Composable
internal fun MonthProgress(status: BudgetStatus, currency: String) {
    val locale = appLocale()
    val color = levelColor(status.level)
    val track = MaterialTheme.colorScheme.surface
    val marker = MaterialTheme.colorScheme.onSurface
    val description = stringResource(
        R.string.expense_cd_progress, Money.format(status.spent, currency, locale), Money.format(status.limit, currency, locale), status.percent,
    )
    Column(Modifier.semantics(mergeDescendants = true) { contentDescription = description }, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Canvas(Modifier.fillMaxWidth().height(16.dp)) {
            val radius = androidx.compose.ui.geometry.CornerRadius(size.height / 2)
            drawRoundRect(track, size = size, cornerRadius = radius)
            val filled = size.width * (status.percent / 100f).coerceIn(0f, 1f)
            if (filled > 0f) drawRoundRect(color, size = Size(filled, size.height), cornerRadius = radius)
            val x = size.width * status.warnPercent.coerceIn(1, 100) / 100f
            drawLine(marker, Offset(x, 0f), Offset(x, size.height), strokeWidth = 2.dp.toPx())
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("${Money.format(status.spent, currency, locale)} · ${status.percent}%", style = MaterialTheme.typography.bodySmall, color = color)
            Text(Money.format(status.limit, currency, locale), style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** Cumulative spend of the month as a line, with the even budget pace as a dashed line when a budget is set. */
@Composable
internal fun DailyLine(points: List<DayPoint>, currency: String) {
    val locale = appLocale()
    val line = MaterialTheme.colorScheme.primary
    val paceColor = MaterialTheme.colorScheme.tertiary
    val axis = MaterialTheme.colorScheme.outlineVariant
    val last = points.lastOrNull()
    val hasPace = points.any { it.pace != null }
    val description = stringResource(
        R.string.expense_cd_daily, Money.format(last?.cumulative ?: 0, currency, locale), last?.day ?: 0,
        if (hasPace) " " + stringResource(R.string.expense_cd_daily_pace, Money.format(last?.pace ?: 0, currency, locale)) else "",
    )
    val maxValue = maxOf(points.maxOfOrNull { it.cumulative } ?: 0L, points.maxOfOrNull { it.pace ?: 0L } ?: 0L, 1L).toFloat()
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Canvas(Modifier.fillMaxWidth().height(110.dp).semantics { contentDescription = description }) {
            val n = (points.size - 1).coerceAtLeast(1)
            val fullDays = points.size.coerceAtLeast(2)
            fun x(i: Int) = size.width * i / (if (hasPace) fullDays - 1 else n).coerceAtLeast(1)
            fun y(v: Long) = size.height - size.height * v / maxValue
            drawLine(axis, Offset(0f, size.height), Offset(size.width, size.height), strokeWidth = 1.dp.toPx())
            if (hasPace) {
                val dashed = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))
                drawLine(paceColor, Offset(0f, y(0)), Offset(size.width, y(points.last().pace ?: 0)), strokeWidth = 2.dp.toPx(), pathEffect = dashed)
            }
            val path = Path()
            points.forEachIndexed { i, p -> if (i == 0) path.moveTo(x(i), y(p.cumulative)) else path.lineTo(x(i), y(p.cumulative)) }
            drawPath(path, line, style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round))
            if (last != null) drawCircle(line, 4.dp.toPx(), Offset(x(points.size - 1), y(last.cumulative)))
        }
        Row(Modifier.fillMaxWidth().clearAndSetSemantics {}, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            LegendDot(line, stringResource(R.string.expense_chart_spent_line))
            if (hasPace) LegendDot(paceColor, stringResource(R.string.expense_chart_pace_line))
        }
    }
}

@Composable
private fun LegendDot(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.size(10.dp).background(color, CircleShape))
        Text(label, style = MaterialTheme.typography.bodySmall)
    }
}

/** Totals of the last months as bars, the selected month last and highlighted. */
@Composable
internal fun MonthBars(bars: List<MonthBar>, currency: String) {
    val locale = appLocale()
    val highlight = MaterialTheme.colorScheme.primary
    val others = MaterialTheme.colorScheme.secondary.copy(alpha = 0.5f)
    val axis = MaterialTheme.colorScheme.outlineVariant
    val labels = bars.map { it.month.month.getDisplayName(TextStyle.SHORT, locale) }
    val summary = bars.indices.joinToString(", ") { "${labels[it]} ${Money.format(bars[it].total, currency, locale)}" }
    val description = stringResource(R.string.expense_cd_months, summary)
    val maxValue = (bars.maxOfOrNull { it.total } ?: 0L).coerceAtLeast(1L).toFloat()
    Column(Modifier.semantics { contentDescription = description }, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Canvas(Modifier.fillMaxWidth().height(110.dp)) {
            val slot = size.width / bars.size
            val barWidth = slot * 0.6f
            drawLine(axis, Offset(0f, size.height), Offset(size.width, size.height), strokeWidth = 1.dp.toPx())
            bars.forEachIndexed { i, bar ->
                val h = size.height * bar.total / maxValue
                if (h > 0f) {
                    drawRoundRect(
                        if (i == bars.lastIndex) highlight else others,
                        topLeft = Offset(slot * i + (slot - barWidth) / 2, size.height - h), size = Size(barWidth, h),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(4.dp.toPx()),
                    )
                }
            }
        }
        Row(Modifier.fillMaxWidth().clearAndSetSemantics {}) {
            labels.forEach { Text(it, style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center, modifier = Modifier.weight(1f)) }
        }
    }
}

/** The items that cost the most this month, each with a bar relative to the first. */
@Composable
internal fun TopItems(items: List<TopItem>, currency: String) {
    val locale = appLocale()
    val color = MaterialTheme.colorScheme.primary
    val max = items.maxOf { it.total }.coerceAtLeast(1L).toFloat()
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        items.forEach { item ->
            Column {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(item.title + if (item.count > 1) " ×${item.count}" else "", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    Text(Money.format(item.total, currency, locale), style = MaterialTheme.typography.bodySmall)
                }
                Canvas(Modifier.fillMaxWidth().height(6.dp)) {
                    drawRoundRect(color, size = Size(size.width * item.total / max, size.height), cornerRadius = androidx.compose.ui.geometry.CornerRadius(3.dp.toPx()))
                }
            }
        }
    }
}

/** Product bars side by side with a label and a value, each bar relative to the biggest. [format] writes a value. */
@Composable
internal fun ProductBars(bars: List<ProductBar>, format: (Long) -> String, description: String) {
    val color = MaterialTheme.colorScheme.primary
    val max = bars.maxOfOrNull { it.value }?.coerceAtLeast(1L)?.toFloat() ?: 1f
    Column(Modifier.semantics(mergeDescendants = true) { contentDescription = description }, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        bars.forEach { bar ->
            Column {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(bar.label, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    Text(format(bar.value), style = MaterialTheme.typography.bodySmall)
                }
                Canvas(Modifier.fillMaxWidth().height(6.dp)) {
                    drawRoundRect(color, size = Size(size.width * bar.value / max, size.height), cornerRadius = androidx.compose.ui.geometry.CornerRadius(3.dp.toPx()))
                }
            }
        }
    }
}

/** Columns for the last months of one value, the last one highlighted. [labels] and [values] have the same size. */
@Composable
internal fun ValueColumns(labels: List<String>, values: List<Long>, description: String) {
    val highlight = MaterialTheme.colorScheme.primary
    val others = MaterialTheme.colorScheme.secondary.copy(alpha = 0.5f)
    val axis = MaterialTheme.colorScheme.outlineVariant
    val max = (values.maxOrNull() ?: 0L).coerceAtLeast(1L).toFloat()
    Column(Modifier.semantics { contentDescription = description }, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Canvas(Modifier.fillMaxWidth().height(90.dp)) {
            val slot = size.width / values.size.coerceAtLeast(1)
            val barWidth = slot * 0.6f
            drawLine(axis, Offset(0f, size.height), Offset(size.width, size.height), strokeWidth = 1.dp.toPx())
            values.forEachIndexed { i, v ->
                val h = size.height * v / max
                if (h > 0f) {
                    drawRoundRect(
                        if (i == values.lastIndex) highlight else others,
                        topLeft = Offset(slot * i + (slot - barWidth) / 2, size.height - h), size = Size(barWidth, h),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(4.dp.toPx()),
                    )
                }
            }
        }
        Row(Modifier.fillMaxWidth().clearAndSetSemantics {}) {
            labels.forEach { Text(it, style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center, modifier = Modifier.weight(1f)) }
        }
    }
}

/** The unit price of a product month after month as a line with a dot per month with a purchase. */
@Composable
internal fun PriceLine(points: List<PricePoint>, currency: String) {
    val locale = appLocale()
    val line = MaterialTheme.colorScheme.primary
    val axis = MaterialTheme.colorScheme.outlineVariant
    val summary = points.joinToString(", ") { "${it.month.month.getDisplayName(TextStyle.SHORT, locale)} ${Money.format(it.priceMinor, currency, locale)}" }
    val description = stringResource(R.string.inventory_cd_price, summary)
    val max = points.maxOf { it.priceMinor }
    val min = points.minOf { it.priceMinor }
    val span = (max - min).coerceAtLeast(1L).toFloat()
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Canvas(Modifier.fillMaxWidth().height(90.dp).semantics { contentDescription = description }) {
            val pad = 6.dp.toPx()
            fun x(i: Int) = if (points.size == 1) size.width / 2 else size.width * i / (points.size - 1)
            fun y(v: Long) = if (max == min) size.height / 2 else pad + (size.height - 2 * pad) * (1f - (v - min) / span)
            drawLine(axis, Offset(0f, size.height), Offset(size.width, size.height), strokeWidth = 1.dp.toPx())
            val path = Path()
            points.forEachIndexed { i, p -> if (i == 0) path.moveTo(x(i), y(p.priceMinor)) else path.lineTo(x(i), y(p.priceMinor)) }
            if (points.size > 1) drawPath(path, line, style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round))
            points.forEachIndexed { i, p -> drawCircle(line, 4.dp.toPx(), Offset(x(i), y(p.priceMinor))) }
        }
        Row(Modifier.fillMaxWidth().clearAndSetSemantics {}, horizontalArrangement = Arrangement.SpaceBetween) {
            Text(points.first().month.month.getDisplayName(TextStyle.SHORT, locale), style = MaterialTheme.typography.labelSmall)
            Text(Money.format(min, currency, locale) + " - " + Money.format(max, currency, locale), style = MaterialTheme.typography.labelSmall)
            Text(points.last().month.month.getDisplayName(TextStyle.SHORT, locale), style = MaterialTheme.typography.labelSmall)
        }
    }
}
