# Clay สำหรับ Android

แอป AI แชต Clay เวอร์ชัน Android (Kotlin + Jetpack Compose) สร้างโดย Claycover'Teams
แพ็กเกจ `app.mali.chat` · เวอร์ชัน 9.2

## สร้างไฟล์ APK ด้วย GitHub Actions

1. สร้าง repo ใหม่บน GitHub เช่น `Clay-android`
2. แตกไฟล์ zip แล้วอัปโหลดทุกอย่างในโฟลเดอร์ `ClayAndroid` ขึ้น repo (Add file → Upload files)
3. ตรวจว่ามีไฟล์ `.github/workflows/build-apk.yml` ใน repo ถ้าไม่มี ให้กด Add file → Create new file
   ตั้งชื่อ `.github/workflows/build-apk.yml` แล้ววางเนื้อหาจากไฟล์เดียวกันในโฟลเดอร์นี้
4. ไปที่แท็บ Actions → เลือก "Build Clay APK" → กด Run workflow (รอประมาณ 5–10 นาที)
5. เปิดงานที่เสร็จแล้ว เลื่อนลงไปที่ Artifacts → ดาวน์โหลด `Clay-apk` → แตก zip ได้ `Clay.apk`
6. ส่ง `Clay.apk` เข้ามือถือ แล้วเปิดติดตั้ง (อนุญาต "ติดตั้งแอปที่ไม่รู้จัก" ถ้าเครื่องถาม)

## เปิดใช้ Login ด้วย Google (ทำครั้งเดียว)

ใน Google Cloud Console โปรเจกต์เดียวกับที่ใช้กับ iPhone:

1. APIs & Services → Credentials → Create credentials → OAuth client ID
2. Application type: **Android**
3. Package name: `app.mali.chat`
4. SHA-1: `11:CD:D3:1A:D5:8C:88:69:0C:59:D6:A9:D5:AD:C7:56:00:9C:57:E4`
5. กด Create (ไม่ต้องใส่ Client ID ในแอป Android ระบบจับคู่จากแพ็กเกจ + SHA-1 ให้เอง)

ถ้าจะใช้ Gmail / Drive ใน Clay: เปิด Gmail API และ Google Drive API และเพิ่มอีเมลใน Test users
(ล็อกอินพื้นฐานใช้ได้ทุกคน ส่วน Gmail/Drive เปิดทีหลังได้ใน ตั้งค่า → Google)

## หมายเหตุ

- ไฟล์ `app/clay-release.jks` คือกุญแจเซ็นแอป ใช้ตัวเดิมตลอดเพื่อให้อัปเดตทับกันได้ และ SHA-1 ด้านบนมาจากไฟล์นี้
  ถ้าเปลี่ยนกุญแจ ต้องไปแก้ SHA-1 ใน Google Cloud ด้วย
- ข้อมูลแชต ความจำ และ API key เก็บในเครื่องเท่านั้น
