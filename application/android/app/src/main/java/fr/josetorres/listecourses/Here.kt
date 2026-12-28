package fr.josetorres.listecourses

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import com.google.android.gms.location.CurrentLocationRequest
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/** La position du téléphone, demandée seulement au moment d'un achat (GEN-8). */
class Here(private val context: Context) {
    // À part de la base : la déconnexion l'efface, et ce refus doit lui survivre
    private val choices = context.getSharedPreferences("location", Context.MODE_PRIVATE)

    /** Réglage de la personne (MAG-11). */
    var wanted: Boolean
        get() = choices.getBoolean("wanted", true)
        set(value) = choices.edit().putBoolean("wanted", value).apply()

    /** L'explication a déjà été montrée : elle ne revient pas à chaque achat (MAG-10). */
    var explained: Boolean
        get() = choices.getBoolean("explained", false)
        set(value) = choices.edit().putBoolean("explained", value).apply()

    /** La position approximative ne suffit pas à reconnaître un magasin. */
    val allowed get() = context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission") // allowed
    suspend fun fix(): Fix? {
        if (!wanted || !allowed) return null
        val request = CurrentLocationRequest.Builder()
            .setPriority(Priority.PRIORITY_HIGH_ACCURACY).setMaxUpdateAgeMillis(30_000).setDurationMillis(15_000).build()
        val stop = CancellationTokenSource()
        return suspendCancellableCoroutine { waiting ->
            waiting.invokeOnCancellation { stop.cancel() }
            LocationServices.getFusedLocationProviderClient(context).getCurrentLocation(request, stop.token).addOnCompleteListener { task ->
                // Rien aussi quand la localisation est coupée sur le téléphone, ou sans les services Google
                val found = if (task.isSuccessful) task.result else null
                waiting.resume(found?.let { Fix(it.latitude, it.longitude, if (it.hasAccuracy()) it.accuracy else Float.MAX_VALUE, System.currentTimeMillis()) })
            }
        }
    }
}
