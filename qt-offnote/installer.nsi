Unicode true
!include "MUI2.nsh"

; The version comes from project() in CMakeLists.txt via build\version.nsh (written by
; build.bat). makensis /DVERSION=x.y.z still overrides it.
!ifndef VERSION
!include /NONFATAL "${__FILEDIR__}\build\version.nsh"
!endif
!ifndef VERSION
!error "VERSION is not set: run build.bat first, or pass /DVERSION=x.y.z"
!endif

Name "Offnote ${VERSION}"
VIProductVersion "${VERSION}.0"
VIAddVersionKey /LANG=1033 "ProductName" "Offnote"
VIAddVersionKey /LANG=1033 "FileDescription" "Offnote installer"
VIAddVersionKey /LANG=1033 "ProductVersion" "${VERSION}"
VIAddVersionKey /LANG=1033 "FileVersion" "${VERSION}"
VIAddVersionKey /LANG=1033 "LegalCopyright" "Offnote contributors, Apache-2.0"
OutFile "..\dist\Offnote-${VERSION}-Windows-x64-Setup.exe"
InstallDir "$LOCALAPPDATA\Programs\Offnote"
RequestExecutionLevel user
SetCompressor /SOLID lzma

!define MUI_ABORTWARNING
!insertmacro MUI_PAGE_INSTFILES
!insertmacro MUI_UNPAGE_CONFIRM
!insertmacro MUI_UNPAGE_INSTFILES
!insertmacro MUI_LANGUAGE "English"

Section "Install"
  SetOutPath "$INSTDIR"
  File /r "..\dist\Offnote-Windows-x64\*"
  ; Preserve the user's autostart choice while replacing a source-build path.
  ReadRegStr $0 HKCU "Software\Microsoft\Windows\CurrentVersion\Run" "OffnoteQt"
  StrCmp $0 "" +2
    WriteRegStr HKCU "Software\Microsoft\Windows\CurrentVersion\Run" "OffnoteQt" '"$INSTDIR\Offnote.exe"'
  ; Remove the retired desktop client's startup entry only when it names its old path.
  ReadRegStr $0 HKCU "Software\Microsoft\Windows\CurrentVersion\Run" "Offnote"
  StrCmp $0 "$LOCALAPPDATA\Offnote\offnote.exe" 0 +2
    DeleteRegValue HKCU "Software\Microsoft\Windows\CurrentVersion\Run" "Offnote"
  StrCmp $0 "$LOCALAPPDATA\Offnote\offnote.exe " 0 +2
    DeleteRegValue HKCU "Software\Microsoft\Windows\CurrentVersion\Run" "Offnote"
  WriteUninstaller "$INSTDIR\Uninstall.exe"
  CreateDirectory "$SMPROGRAMS\Offnote"
  CreateShortcut "$SMPROGRAMS\Offnote\Offnote.lnk" "$INSTDIR\Offnote.exe"
  CreateShortcut "$SMPROGRAMS\Offnote\Uninstall Offnote.lnk" "$INSTDIR\Uninstall.exe"
  WriteRegStr HKCU "Software\Microsoft\Windows\CurrentVersion\Uninstall\Offnote" "DisplayName" "Offnote"
  WriteRegStr HKCU "Software\Microsoft\Windows\CurrentVersion\Uninstall\Offnote" "DisplayVersion" "${VERSION}"
  WriteRegStr HKCU "Software\Microsoft\Windows\CurrentVersion\Uninstall\Offnote" "DisplayIcon" "$INSTDIR\Offnote.exe"
  WriteRegStr HKCU "Software\Microsoft\Windows\CurrentVersion\Uninstall\Offnote" "UninstallString" '"$INSTDIR\Uninstall.exe"'
  WriteRegDWORD HKCU "Software\Microsoft\Windows\CurrentVersion\Uninstall\Offnote" "NoModify" 1
  WriteRegDWORD HKCU "Software\Microsoft\Windows\CurrentVersion\Uninstall\Offnote" "NoRepair" 1
SectionEnd

Section "Uninstall"
  Delete "$SMPROGRAMS\Offnote\Offnote.lnk"
  Delete "$SMPROGRAMS\Offnote\Uninstall Offnote.lnk"
  RMDir "$SMPROGRAMS\Offnote"
  DeleteRegKey HKCU "Software\Microsoft\Windows\CurrentVersion\Uninstall\Offnote"
  ReadRegStr $0 HKCU "Software\Microsoft\Windows\CurrentVersion\Run" "OffnoteQt"
  StrCmp $0 '"$INSTDIR\Offnote.exe"' 0 +2
    DeleteRegValue HKCU "Software\Microsoft\Windows\CurrentVersion\Run" "OffnoteQt"
  RMDir /r "$INSTDIR"
SectionEnd
