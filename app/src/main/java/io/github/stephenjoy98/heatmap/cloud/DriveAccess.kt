package io.github.stephenjoy98.heatmap.cloud

import android.accounts.Account as GoogleAccount
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import com.google.firebase.auth.FirebaseAuth
import io.github.stephenjoy98.common.drive.DriveFolder
import io.github.stephenjoy98.common.drive.DriveNotAllowed
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

/**
 * Google's permission for the app's own folder in the person's Google Drive ([DriveFolder.SCOPE] only), for the account they signed in
 * with: the backup must go to that account, not another one on the phone.
 */
object DriveAccess {
    private fun request(email: String) = AuthorizationRequest.builder()
        .setRequestedScopes(listOf(Scope(DriveFolder.SCOPE)))
        .setAccount(GoogleAccount(email, "com.google"))
        .build()

    private fun email(): String = FirebaseAuth.getInstance().currentUser?.email ?: throw DriveNotAllowed()

    /**
     * An access token, without asking anything: [DriveNotAllowed] if the person has to be asked first (on the Backup page). A token
     * Drive [refused] is cleared first, so that a new one comes.
     */
    suspend fun token(context: Context, refused: String?): String {
        val client = Identity.getAuthorizationClient(context)
        if (refused != null) runCatching { client.clearToken(ClearTokenRequest.builder().setToken(refused).build()).await() }
        val result = client.authorize(request(email())).await()
        if (result.hasResolution()) throw DriveNotAllowed()
        return result.accessToken ?: throw DriveNotAllowed()
    }

    /**
     * Asks the person with Google's own question, if it has to. Returns the function for the Backup page's button: [onAllowed] runs once
     * Drive is allowed; "No" on Google's question is no error and does nothing; [onError] gets anything else.
     */
    @Composable
    fun rememberAsk(onAllowed: () -> Unit, onError: (String) -> Unit): () -> Unit {
        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
            val granted = runCatching { Identity.getAuthorizationClient(context).getAuthorizationResultFromIntent(r.data) }.getOrNull()
            if (granted?.grantedScopes?.contains(DriveFolder.SCOPE) == true) onAllowed()
        }
        return {
            scope.launch {
                try {
                    val result = Identity.getAuthorizationClient(context).authorize(request(email())).await()
                    val ask = result.pendingIntent
                    if (result.hasResolution() && ask != null) launcher.launch(IntentSenderRequest.Builder(ask.intentSender).build())
                    else onAllowed()
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    onError(e.message ?: "Google Drive can't be asked just now")
                }
            }
        }
    }
}
