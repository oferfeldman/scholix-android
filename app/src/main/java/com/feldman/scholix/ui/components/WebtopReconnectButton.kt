package com.feldman.scholix.ui.components

import android.content.Context
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.feldman.motion.MotionButton
import com.feldman.scholix.api.PlatformStorage
import com.feldman.scholix.api.platforms.WebtopPlatform
import com.feldman.scholix.ui.WebtopSignInActivity
import com.feldman.scholix.ui.WebtopSignIns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal const val WEBTOP_SIGN_IN_LABEL = "Sign in on Webtop"

/**
 * Opens Webtop's own sign-in page inside Scholix for the Webtop account [accountId]; with no ID,
 * for the Webtop account that is signed out, or the only one. The session it ends with is saved
 * into that account. With no Webtop account at all, the sign-in adds one.
 */
internal suspend fun openWebtopSignIn(context: Context, accountId: String? = null) {
    val account = withContext(Dispatchers.IO) {
        val accounts = PlatformStorage.loadPlatforms(context).filterIsInstance<WebtopPlatform>()
        accounts.firstOrNull { it.id == accountId }
            ?: accounts.firstOrNull { !it.isLoggedIn() }
            ?: accounts.firstOrNull()
    }
    context.startActivity(WebtopSignInActivity.intent(context, account))
}

/** [onSignedIn] runs when a sign-in on Webtop's page has been saved, typically to load the page again. */
@Composable
internal fun WebtopReconnectButton(accountId: String? = null, onSignedIn: (() -> Unit)? = null) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val signedIn = rememberUpdatedState(onSignedIn)
    val seen = remember { WebtopSignIns.completed }
    LaunchedEffect(WebtopSignIns.completed) {
        if (WebtopSignIns.completed != seen) signedIn.value?.invoke()
    }
    MotionButton(text = WEBTOP_SIGN_IN_LABEL, onClick = { scope.launch { openWebtopSignIn(context, accountId) } })
}

/**
 * The full-width button of a Webtop sign-in form: signs in on Webtop's own page inside Scholix.
 * With [accountId] it signs that account in again; without one it adds a new account.
 * [onSignedIn] runs once the session is saved.
 */
@Composable
internal fun WebtopPageSignInButton(enabled: Boolean, accountId: String? = null, onSignedIn: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val signedIn = rememberUpdatedState(onSignedIn)
    val seen = remember { WebtopSignIns.completed }
    LaunchedEffect(WebtopSignIns.completed) {
        if (WebtopSignIns.completed != seen) signedIn.value()
    }
    MotionButton(text = WEBTOP_SIGN_IN_LABEL, enabled = enabled, modifier = Modifier.fillMaxWidth(), onClick = {
        if (accountId == null) context.startActivity(WebtopSignInActivity.intent(context, null))
        else scope.launch { openWebtopSignIn(context, accountId) }
    })
    Spacer(Modifier.height(8.dp))
}
