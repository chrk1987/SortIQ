; Windows installer: the app, its own copy of Java, and Start menu / desktop shortcuts.
; Built by build-exe.sh, which passes VERSION, JAR, RUNTIME, ICON and OUT.
Unicode true
!include "MUI2.nsh"
!include "x64.nsh"

Name "StorIQ"
OutFile "${OUT}"
; For this user only, so no administrator password. The place is fixed, so uninstalling can only touch StorIQ's folder.
RequestExecutionLevel user
InstallDir "$LOCALAPPDATA\Programs\StorIQ"
SetCompressor /SOLID lzma

VIProductVersion "${VERSION}.0"
VIAddVersionKey "ProductName" "StorIQ"
VIAddVersionKey "FileDescription" "StorIQ installer"
VIAddVersionKey "FileVersion" "${VERSION}"
VIAddVersionKey "LegalCopyright" "StorIQ"

!define UNINSTALL_KEY "Software\Microsoft\Windows\CurrentVersion\Uninstall\StorIQ"
!define MUI_ICON "${ICON}"
!define MUI_UNICON "${ICON}"
!define MUI_FINISHPAGE_RUN "$INSTDIR\runtime\bin\javaw.exe"
!define MUI_FINISHPAGE_RUN_PARAMETERS '-jar $\"$INSTDIR\StorIQ.jar$\"'
!define MUI_FINISHPAGE_RUN_TEXT "Open StorIQ"

!insertmacro MUI_PAGE_WELCOME
!insertmacro MUI_PAGE_INSTFILES
!insertmacro MUI_PAGE_FINISH
!insertmacro MUI_UNPAGE_CONFIRM
!insertmacro MUI_UNPAGE_INSTFILES
!insertmacro MUI_LANGUAGE "English"

Function .onInit
  ${IfNot} ${RunningX64}
    MessageBox MB_ICONSTOP "StorIQ needs 64-bit Windows."
    Abort
  ${EndIf}
FunctionEnd

Section
  ; An older version's Java must not be mixed with the new one.
  RMDir /r "$INSTDIR\runtime"
  SetOutPath "$INSTDIR\runtime"
  File /r "${RUNTIME}/*"
  SetOutPath "$INSTDIR"
  File "/oname=StorIQ.jar" "${JAR}"
  File "/oname=StorIQ.ico" "${ICON}"
  WriteUninstaller "$INSTDIR\Uninstall.exe"

  CreateShortcut "$SMPROGRAMS\StorIQ.lnk" "$INSTDIR\runtime\bin\javaw.exe" '-jar "$INSTDIR\StorIQ.jar"' "$INSTDIR\StorIQ.ico"
  CreateShortcut "$DESKTOP\StorIQ.lnk" "$INSTDIR\runtime\bin\javaw.exe" '-jar "$INSTDIR\StorIQ.jar"' "$INSTDIR\StorIQ.ico"

  WriteRegStr HKCU "${UNINSTALL_KEY}" "DisplayName" "StorIQ"
  WriteRegStr HKCU "${UNINSTALL_KEY}" "DisplayVersion" "${VERSION}"
  WriteRegStr HKCU "${UNINSTALL_KEY}" "DisplayIcon" "$INSTDIR\StorIQ.ico"
  WriteRegStr HKCU "${UNINSTALL_KEY}" "UninstallString" '"$INSTDIR\Uninstall.exe"'
  WriteRegDWORD HKCU "${UNINSTALL_KEY}" "NoModify" 1
  WriteRegDWORD HKCU "${UNINSTALL_KEY}" "NoRepair" 1
SectionEnd

Section "Uninstall"
  Delete "$SMPROGRAMS\StorIQ.lnk"
  Delete "$DESKTOP\StorIQ.lnk"
  RMDir /r "$INSTDIR\runtime"
  Delete "$INSTDIR\StorIQ.jar"
  Delete "$INSTDIR\StorIQ.ico"
  Delete "$INSTDIR\Uninstall.exe"
  RMDir "$INSTDIR"
  DeleteRegKey HKCU "${UNINSTALL_KEY}"
SectionEnd
