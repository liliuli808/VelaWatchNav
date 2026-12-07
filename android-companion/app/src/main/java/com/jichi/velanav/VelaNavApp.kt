package com.jichi.velanav

import android.app.Application
import com.amap.api.maps.MapsInitializer
import com.amap.api.services.core.ServiceSettings

class VelaNavApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // 高德 SDK 隐私合规声明（个人自用侧载前必须在调用任何高德接口前执行）
        MapsInitializer.updatePrivacyShow(this, true, true)
        MapsInitializer.updatePrivacyAgree(this, true)
        ServiceSettings.updatePrivacyShow(this, true, true)
        ServiceSettings.updatePrivacyAgree(this, true)
    }
}
