package eg.ahmed.datameter

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** بعد ما التليفون يرجع يشتغل، الخدمة ترجع تقيس وتقفل الجلسة القديمة. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            MeterService.start(context)
        }
    }
}
