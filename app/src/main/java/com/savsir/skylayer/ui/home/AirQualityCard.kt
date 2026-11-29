package com.savsir.skylayer.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.savsir.skylayer.R
import com.savsir.skylayer.domain.model.AirQuality
import com.savsir.skylayer.domain.model.AqiLevel
import kotlin.math.roundToInt

/** The European AQI with its level, a 0–100 bar and the particle values; draws nothing without an AQI. */
@Composable
internal fun AirQualityCard(air: AirQuality, modifier: Modifier = Modifier) {
    val aqi = air.europeanAqi ?: return
    val level = AqiLevel.fromEuropeanAqi(aqi)
    Surface(
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = stringResource(R.string.home_air_quality_title),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.Bottom
            ) {
                Text(text = aqi.toString(), style = MaterialTheme.typography.displaySmall)
                Text(
                    text = stringResource(level.labelRes),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(bottom = 6.dp)
                )
            }
            LinearProgressIndicator(
                progress = { aqi.coerceIn(0, 100) / 100f },
                modifier = Modifier.fillMaxWidth()
            )
            val values = listOfNotNull(
                air.pm25?.let { "PM2.5 " + stringResource(R.string.home_dust_value, it.roundToInt()) },
                air.pm10?.let { "PM10 " + stringResource(R.string.home_dust_value, it.roundToInt()) },
                air.dust?.let {
                    stringResource(R.string.home_dust) + " " + stringResource(R.string.home_dust_value, it.roundToInt())
                }
            )
            if (values.isNotEmpty()) {
                Text(
                    text = values.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
