# 森林助手 · 澎湃 OS 一键授权脚本（每次安装/更新 APK 后执行一次）
# 用法: powershell -ExecutionPolicy Bypass -File tools\grant.ps1
$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
$P = "com.antforest.auto"
$sh = @"
appops set $P ACCESS_RESTRICTED_SETTINGS allow
appops set $P PROJECT_MEDIA allow
appops set $P SYSTEM_ALERT_WINDOW allow
appops set $P TURN_SCREEN_ON allow
appops set $P RUN_IN_BACKGROUND allow
appops set $P RUN_ANY_IN_BACKGROUND allow
appops set $P USE_FULL_SCREEN_INTENT allow
appops set $P 10008 allow
appops set $P 10020 allow
appops set $P 10021 allow
dumpsys deviceidle whitelist +$P >/dev/null
pm grant $P android.permission.POST_NOTIFICATIONS
cur=`$(settings get secure enabled_accessibility_services)
case "`$cur" in *$P*) ;; null|"") settings put secure enabled_accessibility_services $P/.AutoService;; *) settings put secure enabled_accessibility_services "`$cur:$P/.AutoService";; esac
settings put secure accessibility_enabled 1
echo "---- verify ----"
appops get $P | grep -E "SYSTEM_ALERT|TURN_SCREEN|RUN_ANY|PROJECT_MEDIA|RESTRICTED|MIUIOP\(100(08|20|21)\)"
echo "a11y=`$(settings get secure enabled_accessibility_services)"
"@ -replace "`r", ""
$sh | & $adb shell sh
& $adb shell "am broadcast -a com.antforest.auto.DEBUG -p $P --es cmd keepalive" | Out-Null
