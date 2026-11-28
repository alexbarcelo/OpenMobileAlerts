package io.github.alexbarcelo.openmobilealerts.ui

import android.text.format.DateUtils
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import io.github.alexbarcelo.openmobilealerts.R

/** "5 minutes ago"-style text for an epoch-millis timestamp. */
fun relativeTime(millis: Long): String =
    DateUtils.getRelativeTimeSpanString(millis, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()

@Composable
fun relativeTimeOrNever(millis: Long?): String =
    if (millis == null) stringResource(R.string.never) else relativeTime(millis)
