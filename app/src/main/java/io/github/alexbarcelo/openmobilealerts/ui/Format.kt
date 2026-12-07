package io.github.alexbarcelo.openmobilealerts.ui

import android.text.format.DateUtils
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import io.github.alexbarcelo.openmobilealerts.R
import io.github.alexbarcelo.openmobilealerts.alerts.CheckInterval

/** "5 minutes ago"-style text for an epoch-millis timestamp. */
fun relativeTime(millis: Long): String =
    DateUtils.getRelativeTimeSpanString(millis, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()

@Composable
fun relativeTimeOrNever(millis: Long?): String =
    if (millis == null) stringResource(R.string.never) else relativeTime(millis)

/** "Every 8 hours"-style label of a check interval. */
@Composable
fun checkIntervalLabel(interval: CheckInterval): String = stringResource(
    when (interval) {
        CheckInterval.H1 -> R.string.interval_h1
        CheckInterval.H4 -> R.string.interval_h4
        CheckInterval.H8 -> R.string.interval_h8
        CheckInterval.D1 -> R.string.interval_d1
        CheckInterval.D2 -> R.string.interval_d2
        CheckInterval.D4 -> R.string.interval_d4
        CheckInterval.W1 -> R.string.interval_w1
    },
)
