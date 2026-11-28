package io.github.alexbarcelo.openmobilealerts.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.alexbarcelo.openmobilealerts.AppContainer
import io.github.alexbarcelo.openmobilealerts.OmaApplication

/** Creates a view model from the app container. [key] distinguishes instances of the same class. */
@Composable
inline fun <reified VM : ViewModel> containerViewModel(
    key: String? = null,
    crossinline create: (AppContainer) -> VM,
): VM {
    val container = (LocalContext.current.applicationContext as OmaApplication).container
    return viewModel(key = key) { create(container) }
}
