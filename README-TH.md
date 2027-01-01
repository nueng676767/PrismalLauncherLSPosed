# Prismal Launcher — คู่มือติดตั้ง

**เวอร์ชัน:** 1.2.1  
**แพ็กเกจเป้าหมาย:** `com.transsion.XOSLauncher`  
**Framework:** LSPosed Modern API / libxposed

## Build APK

โปรเจกต์มี GitHub Actions อยู่แล้ว:

1. แตก ZIP แล้วอัปโหลดโฟลเดอร์ `PrismalLauncherLSPosed` เข้า GitHub repository ใหม่
2. เปิดแท็บ **Actions** แล้วเลือก workflow **Build Prismal Launcher LSPosed**
3. กด **Run workflow** หรือ push โค้ดขึ้น branch `main`
4. ดาวน์โหลด artifact ชื่อ `PrismalLauncher-debug` แล้วนำ `app-debug.apk` ออกมา

หรือ build ในเครื่องที่ติดตั้ง JDK 17 และ Android SDK Platform 37:

```bash
./gradlew --no-daemon assembleDebug
```

ไฟล์ APK จะอยู่ที่ `app/build/outputs/apk/debug/app-debug.apk`

## ติดตั้ง

1. ติดตั้ง APK เป็นแอปปกติ
2. เปิด LSPosed แล้วเปิดใช้ **Prismal Launcher**
3. Scope ต้องมีแค่ `com.transsion.XOSLauncher`
4. เปิดแอป Prismal Launcher เพื่อตรวจสอบการเชื่อมต่อ LSPosed Service
5. รีสตาร์ต XOS Launcher หรือ force-stop แล้วกลับหน้า Home

## พื้นผิวที่ตรวจจับ

Dock/Hotseat, Folder, Search, Widget, App Drawer และกลุ่ม View ที่เป็น App Icon/Shortcut พร้อมตัวปรับ Blur, Refraction, Tint และ Chromatic Dispersion

## หมายเหตุ

ตัวตรวจจับใช้ class name, resource ID และขนาด View แบบ heuristic เพราะยังไม่มี View hierarchy dump จาก XOS Launcher เวอร์ชันจริงของเครื่องทดสอบ หากบางส่วนไม่ขึ้น ให้ดู log:

```bash
adb logcat -s PrismalLauncher
```

Renderer ใช้ AGSL `RuntimeShader` บน API 33+ และ `RenderEffect` blur fallback บน API 31–32 ส่วน wallpaper/hardware surface ที่อยู่นอก View hierarchy อาจไม่ถูกรวมใน snapshot จึงต้องทดสอบกับ XOS 16 จริงก่อนใช้เป็นประจำ
