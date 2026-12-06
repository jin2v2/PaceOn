package com.isixs.paceon.health

import android.app.Activity
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class HealthRationaleActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val padding = (24 * resources.displayMetrics.density).toInt()
            setPadding(padding, padding, padding, padding)
        }
        content.addView(TextView(this).apply { text = "Samsung Health 기록 연결"; textSize = 24f })
        content.addView(TextView(this).apply {
            textSize = 16f
            text = "\nPaceOn은 사용자가 가져오기를 누를 때 Health Connect에 공유된 Samsung Health의 러닝 기록을 읽습니다.\n\n운동 읽기 권한으로 시작·종료 시각과 러닝 종류를 확인합니다. 거리·심박 권한은 해당 러닝 시간대의 거리와 평균 심박을 표시하는 데 사용합니다. 30일 이전 기록 읽기는 지원 기기에서 별도 허용한 경우에만 사용합니다.\n\n가져온 기록은 이 앱의 기기 내부 저장소에 보관하며 서버로 전송하지 않습니다. 다른 앱의 기록을 수정하거나 삭제하지 않습니다. 백그라운드에서 자동으로 가져오지 않습니다.\n\n설정 > Samsung Health에 연결에서 권한을 관리하거나 연결을 해제할 수 있습니다. ‘가져온 기록 삭제’로 PaceOn에 저장된 복사본을 삭제할 수 있습니다. 앱을 삭제하면 이 복사본도 삭제됩니다.\n\nSamsung Health에서 Health Connect에 공유하지 않은 기록은 가져올 수 없습니다. 거리·심박 권한을 거절해도 운동 읽기 권한이 있으면 러닝 목록을 가져올 수 있습니다.\n"
        })
        if (intent.getBooleanExtra("direct", false)) {
            (content.getChildAt(1) as TextView).text = "PaceOn은 가져오기를 누를 때 이 휴대폰의 삼성헬스 운동 기록을 직접 읽습니다. 운동 읽기 권한으로 날짜, 운동 시간, 거리, 평균 심박과 원본 식별 정보를 읽습니다. GPS 경로는 읽지 않습니다. Health Connect와 계정 자동 동기화는 필요하지 않습니다.\n\n복사본은 앱 내부에 보관하며 서버로 보내지 않습니다. 원본을 수정하거나 삭제하지 않으며 자동으로 가져오지 않습니다. 삼성헬스 설정에서 권한을 해제할 수 있습니다. 가져온 기록 삭제 또는 앱 삭제로 복사본을 삭제할 수 있습니다."
        }
        content.addView(Button(this).apply { text = "닫기"; setOnClickListener { finish() } })
        setContentView(ScrollView(this).apply { addView(content) })
    }
}
