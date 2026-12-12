package business.alaya.sanad.ui

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/** بصمة الإصبع قبل الأوامر الحساسة */
class ConfirmActivity : AppCompatActivity() {

    companion object {
        @Volatile private var pending: CompletableDeferred<Boolean>? = null

        suspend fun ask(c: Context, what: String): Boolean {
            val d = CompletableDeferred<Boolean>()
            pending?.complete(false)
            pending = d
            c.startActivity(
                Intent(c, ConfirmActivity::class.java)
                    .putExtra("what", what)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            return withTimeoutOrNull(60000) { d.await() } ?: false
        }

        private fun finishWith(ok: Boolean) {
            pending?.complete(ok)
            pending = null
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prompt = BiometricPrompt(this, ContextCompat.getMainExecutor(this),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    finishWith(true); finish()
                }
                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    finishWith(false); finish()
                }
            })
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("سند — تأكيد")
            .setSubtitle(intent.getStringExtra("what") ?: "")
            .setAllowedAuthenticators(BIOMETRIC_WEAK or DEVICE_CREDENTIAL)
            .build()
        prompt.authenticate(info)
    }

    override fun onDestroy() {
        if (isFinishing) finishWith(false)
        super.onDestroy()
    }
}
