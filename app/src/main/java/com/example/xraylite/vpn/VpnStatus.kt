package com.example.xraylite.vpn

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.RemoteException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** The UI process's view of the state held by the VPN process. */
object VpnStatus : ServiceConnection {

    private val mutableState = MutableStateFlow<VpnState>(VpnState.Disconnected)
    val state: StateFlow<VpnState> = mutableState

    private val receiver = Messenger(Handler(Looper.getMainLooper()) {
        mutableState.value = VpnState.from(it)
        true
    })

    fun bind(context: Context) {
        val intent = Intent(context, XrayVpnService::class.java).setAction(XrayVpnService.ACTION_OBSERVE)
        context.bindService(intent, this, Context.BIND_AUTO_CREATE)
    }

    fun unbind(context: Context) = context.unbindService(this)

    override fun onServiceConnected(name: ComponentName, binder: IBinder) {
        val register = Message.obtain().apply { replyTo = receiver }
        try {
            Messenger(binder).send(register)
        } catch (e: RemoteException) {
            mutableState.value = VpnState.Disconnected
        }
    }

    // The VPN process died, and its tunnel with it.
    override fun onServiceDisconnected(name: ComponentName) {
        mutableState.value = VpnState.Disconnected
    }
}
