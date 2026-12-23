#!/bin/bash
# Se ejecuta con el móvil virtual ya encendido.
P=com.panthercode.tether
mkdir -p salida
adb logcat -c
adb install -r -g app/build/outputs/apk/prueba/app-x86_64-prueba.apk
adb shell cmd appops set $P PROJECT_MEDIA allow
adb install -r "$(find app/build/outputs/apk/androidTest -name '*.apk' | head -1)"
adb shell am instrument -w -r $P.test/androidx.test.runner.AndroidJUnitRunner | tee salida/pruebas.txt
adb pull /sdcard/Android/data/$P/files/fotos salida/ || true
adb logcat -d > salida/registro.txt
grep -E -A25 "FATAL EXCEPTION|Fatal signal" salida/registro.txt | head -60
grep -E 'PRUEBA|tether *:' salida/registro.txt | tail -90

echo "== La versión final, la que se instala de verdad"
adb uninstall $P.test; adb uninstall $P; adb logcat -c
# Empieza con la versión 0.1.0 y luego se actualiza encima, como hará la gente.
curl -sSfL -o /tmp/vieja.apk "https://github.com/$GITHUB_REPOSITORY/raw/3d78280c02b0593c5988308a2b010e0a8acb8b93/Tether-x86_64.apk"
adb install /tmp/vieja.apk
adb shell am start -W -n $P/.Main | tee salida/arranque.txt
sleep 6; adb exec-out screencap -p > salida/final-1.png
S=$(adb shell wm size | grep -oE '[0-9]+x[0-9]+' | tail -1); W=${S%x*}; H=${S#*x}
tap() { adb shell uiautomator dump /sdcard/u.xml >/dev/null; B=$(adb shell cat /sdcard/u.xml | tr '>' '\n' | grep -F "$1" | grep -oE '\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]' | tail -1 | tr '[],' '   '); set -- $B; adb shell input tap $((($1+$3)/2)) $((($2+$4)/2)); sleep 2; }
tap 'content-desc="Empezar"'; tap 'class="android.widget.EditText"'; adb shell input text Prueba; adb shell input keyevent 111; sleep 1
tap 'content-desc="Continuar"'; tap 'content-desc="Ya las tengo apuntadas"'; tap 'content-desc="Ahora no"'
for i in $(seq 1 60); do adb logcat -d -s tether | grep -q 'tor: READY' && break; sleep 4; done
adb exec-out screencap -p > salida/final-2.png
A=$(adb logcat -d -s tether | grep -c 'tor: READY'); adb logcat -c
adb install -r apk/Tether-x86_64.apk && adb shell am start -W -n $P/.Main
for i in $(seq 1 60); do adb logcat -d -s tether | grep -q 'tor: READY' && break; sleep 4; done
adb shell uiautomator dump /sdcard/u.xml >/dev/null; adb shell cat /sdcard/u.xml | grep -q 'Mensajes' && echo "final: actualizada sin perder la cuenta" || { echo "final: al actualizar NO está la cuenta"; touch /tmp/mal; }
tap 'content-desc="Ajustes"'; adb exec-out screencap -p > salida/final-3.png
adb logcat -d > salida/registro-final.txt
adb shell dumpsys meminfo $P | grep -E 'TOTAL( PSS)?:?' | head -2 | tee salida/memoria.txt
ok=0
grep -q 'tor: READY' salida/registro-final.txt && echo "final: Tor listo" || { echo "final: Tor NO llegó a estar listo"; ok=1; }
grep -E 'FATAL EXCEPTION|Fatal signal' salida/registro-final.txt && ok=1
grep -qE '^OK \(' salida/pruebas.txt || ok=1
[ -e /tmp/mal ] && ok=1
exit $ok
