[Setup]
AppId={{9F4C6E3B-2D51-4A88-9B41-7C1D8E2F4A10}
AppName=SC Video Player
AppVersion=1.0.0
AppPublisher=SC Video Player
DefaultDirName={autopf}\SC Video Player
DefaultGroupName=SC Video Player
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
PrivilegesRequired=admin
PrivilegesRequiredOverridesAllowed=dialog
ChangesAssociations=yes
OutputDir=installer_out
OutputBaseFilename=SCVideoPlayer-Setup
Compression=lzma2
SolidCompression=yes
WizardStyle=modern
UninstallDisplayIcon={app}\SCVideoPlayer.exe

[Tasks]
Name: "desktopicon"; Description: "Create a &desktop shortcut"; GroupDescription: "Additional icons:"

[Files]
Source: "dist\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs createallsubdirs

[Icons]
Name: "{group}\SC Video Player"; Filename: "{app}\SCVideoPlayer.exe"
Name: "{group}\Uninstall SC Video Player"; Filename: "{uninstallexe}"
Name: "{autodesktop}\SC Video Player"; Filename: "{app}\SCVideoPlayer.exe"; Tasks: desktopicon

[Registry]
; ProgID definition
Root: HKA; Subkey: "Software\Classes\SCVideoPlayer.Video"; ValueType: string; ValueName: ""; ValueData: "SC Video Player Video"; Flags: uninsdeletekey
Root: HKA; Subkey: "Software\Classes\SCVideoPlayer.Video\DefaultIcon"; ValueType: string; ValueName: ""; ValueData: "{app}\SCVideoPlayer.exe,0"
Root: HKA; Subkey: "Software\Classes\SCVideoPlayer.Video\shell\open\command"; ValueType: string; ValueName: ""; ValueData: """{app}\SCVideoPlayer.exe"" ""%1"""

; Application registration for "Open with" menu
Root: HKA; Subkey: "Software\Classes\Applications\SCVideoPlayer.exe"; ValueType: string; ValueName: "FriendlyAppName"; ValueData: "SC Video Player"; Flags: uninsdeletekey
Root: HKA; Subkey: "Software\Classes\Applications\SCVideoPlayer.exe\shell\open\command"; ValueType: string; ValueName: ""; ValueData: """{app}\SCVideoPlayer.exe"" ""%1"""
Root: HKA; Subkey: "Software\Classes\Applications\SCVideoPlayer.exe\SupportedTypes"; ValueType: string; ValueName: ".webm"; ValueData: ""
Root: HKA; Subkey: "Software\Classes\Applications\SCVideoPlayer.exe\SupportedTypes"; ValueType: string; ValueName: ".mp4"; ValueData: ""
Root: HKA; Subkey: "Software\Classes\Applications\SCVideoPlayer.exe\SupportedTypes"; ValueType: string; ValueName: ".mkv"; ValueData: ""
Root: HKA; Subkey: "Software\Classes\Applications\SCVideoPlayer.exe\SupportedTypes"; ValueType: string; ValueName: ".avi"; ValueData: ""
Root: HKA; Subkey: "Software\Classes\Applications\SCVideoPlayer.exe\SupportedTypes"; ValueType: string; ValueName: ".mov"; ValueData: ""
Root: HKA; Subkey: "Software\Classes\Applications\SCVideoPlayer.exe\SupportedTypes"; ValueType: string; ValueName: ".flv"; ValueData: ""
Root: HKA; Subkey: "Software\Classes\Applications\SCVideoPlayer.exe\SupportedTypes"; ValueType: string; ValueName: ".wmv"; ValueData: ""
Root: HKA; Subkey: "Software\Classes\Applications\SCVideoPlayer.exe\SupportedTypes"; ValueType: string; ValueName: ".m4v"; ValueData: ""
Root: HKA; Subkey: "Software\Classes\Applications\SCVideoPlayer.exe\SupportedTypes"; ValueType: string; ValueName: ".ts"; ValueData: ""
Root: HKA; Subkey: "Software\Classes\Applications\SCVideoPlayer.exe\SupportedTypes"; ValueType: string; ValueName: ".3gp"; ValueData: ""
Root: HKA; Subkey: "Software\Classes\Applications\SCVideoPlayer.exe\SupportedTypes"; ValueType: string; ValueName: ".mpg"; ValueData: ""
Root: HKA; Subkey: "Software\Classes\Applications\SCVideoPlayer.exe\SupportedTypes"; ValueType: string; ValueName: ".mpeg"; ValueData: ""
Root: HKA; Subkey: "Software\Classes\Applications\SCVideoPlayer.exe\SupportedTypes"; ValueType: string; ValueName: ".ogv"; ValueData: ""
Root: HKA; Subkey: "Software\Classes\Applications\SCVideoPlayer.exe\SupportedTypes"; ValueType: string; ValueName: ".vob"; ValueData: ""

; Register in Windows "Open with" list for every video extension
Root: HKA; Subkey: "Software\Classes\.webm\OpenWithProgids"; ValueType: string; ValueName: "SCVideoPlayer.Video"; ValueData: ""; Flags: uninsdeletevalue
Root: HKA; Subkey: "Software\Classes\.mp4\OpenWithProgids"; ValueType: string; ValueName: "SCVideoPlayer.Video"; ValueData: ""; Flags: uninsdeletevalue
Root: HKA; Subkey: "Software\Classes\.mkv\OpenWithProgids"; ValueType: string; ValueName: "SCVideoPlayer.Video"; ValueData: ""; Flags: uninsdeletevalue
Root: HKA; Subkey: "Software\Classes\.avi\OpenWithProgids"; ValueType: string; ValueName: "SCVideoPlayer.Video"; ValueData: ""; Flags: uninsdeletevalue
Root: HKA; Subkey: "Software\Classes\.mov\OpenWithProgids"; ValueType: string; ValueName: "SCVideoPlayer.Video"; ValueData: ""; Flags: uninsdeletevalue
Root: HKA; Subkey: "Software\Classes\.flv\OpenWithProgids"; ValueType: string; ValueName: "SCVideoPlayer.Video"; ValueData: ""; Flags: uninsdeletevalue
Root: HKA; Subkey: "Software\Classes\.wmv\OpenWithProgids"; ValueType: string; ValueName: "SCVideoPlayer.Video"; ValueData: ""; Flags: uninsdeletevalue
Root: HKA; Subkey: "Software\Classes\.m4v\OpenWithProgids"; ValueType: string; ValueName: "SCVideoPlayer.Video"; ValueData: ""; Flags: uninsdeletevalue
Root: HKA; Subkey: "Software\Classes\.ts\OpenWithProgids"; ValueType: string; ValueName: "SCVideoPlayer.Video"; ValueData: ""; Flags: uninsdeletevalue
Root: HKA; Subkey: "Software\Classes\.3gp\OpenWithProgids"; ValueType: string; ValueName: "SCVideoPlayer.Video"; ValueData: ""; Flags: uninsdeletevalue
Root: HKA; Subkey: "Software\Classes\.mpg\OpenWithProgids"; ValueType: string; ValueName: "SCVideoPlayer.Video"; ValueData: ""; Flags: uninsdeletevalue
Root: HKA; Subkey: "Software\Classes\.mpeg\OpenWithProgids"; ValueType: string; ValueName: "SCVideoPlayer.Video"; ValueData: ""; Flags: uninsdeletevalue
Root: HKA; Subkey: "Software\Classes\.ogv\OpenWithProgids"; ValueType: string; ValueName: "SCVideoPlayer.Video"; ValueData: ""; Flags: uninsdeletevalue
Root: HKA; Subkey: "Software\Classes\.vob\OpenWithProgids"; ValueType: string; ValueName: "SCVideoPlayer.Video"; ValueData: ""; Flags: uninsdeletevalue

; Register in Windows 7/8/10/11 Default Apps / Default Programs
Root: HKA; Subkey: "Software\SCVideoPlayer\Capabilities"; ValueType: string; ValueName: "ApplicationName"; ValueData: "SC Video Player"; Flags: uninsdeletekey
Root: HKA; Subkey: "Software\SCVideoPlayer\Capabilities"; ValueType: string; ValueName: "ApplicationDescription"; ValueData: "MX-style dual-engine video player supporting WebM, MKV, MP4, and more"
Root: HKA; Subkey: "Software\SCVideoPlayer\Capabilities\FileAssociations"; ValueType: string; ValueName: ".webm"; ValueData: "SCVideoPlayer.Video"
Root: HKA; Subkey: "Software\SCVideoPlayer\Capabilities\FileAssociations"; ValueType: string; ValueName: ".mp4"; ValueData: "SCVideoPlayer.Video"
Root: HKA; Subkey: "Software\SCVideoPlayer\Capabilities\FileAssociations"; ValueType: string; ValueName: ".mkv"; ValueData: "SCVideoPlayer.Video"
Root: HKA; Subkey: "Software\SCVideoPlayer\Capabilities\FileAssociations"; ValueType: string; ValueName: ".avi"; ValueData: "SCVideoPlayer.Video"
Root: HKA; Subkey: "Software\SCVideoPlayer\Capabilities\FileAssociations"; ValueType: string; ValueName: ".mov"; ValueData: "SCVideoPlayer.Video"
Root: HKA; Subkey: "Software\SCVideoPlayer\Capabilities\FileAssociations"; ValueType: string; ValueName: ".flv"; ValueData: "SCVideoPlayer.Video"
Root: HKA; Subkey: "Software\SCVideoPlayer\Capabilities\FileAssociations"; ValueType: string; ValueName: ".wmv"; ValueData: "SCVideoPlayer.Video"
Root: HKA; Subkey: "Software\SCVideoPlayer\Capabilities\FileAssociations"; ValueType: string; ValueName: ".m4v"; ValueData: "SCVideoPlayer.Video"
Root: HKA; Subkey: "Software\SCVideoPlayer\Capabilities\FileAssociations"; ValueType: string; ValueName: ".ts"; ValueData: "SCVideoPlayer.Video"
Root: HKA; Subkey: "Software\SCVideoPlayer\Capabilities\FileAssociations"; ValueType: string; ValueName: ".3gp"; ValueData: "SCVideoPlayer.Video"
Root: HKA; Subkey: "Software\SCVideoPlayer\Capabilities\FileAssociations"; ValueType: string; ValueName: ".mpg"; ValueData: "SCVideoPlayer.Video"
Root: HKA; Subkey: "Software\SCVideoPlayer\Capabilities\FileAssociations"; ValueType: string; ValueName: ".mpeg"; ValueData: "SCVideoPlayer.Video"
Root: HKA; Subkey: "Software\SCVideoPlayer\Capabilities\FileAssociations"; ValueType: string; ValueName: ".ogv"; ValueData: "SCVideoPlayer.Video"
Root: HKA; Subkey: "Software\SCVideoPlayer\Capabilities\FileAssociations"; ValueType: string; ValueName: ".vob"; ValueData: "SCVideoPlayer.Video"
Root: HKA; Subkey: "Software\RegisteredApplications"; ValueType: string; ValueName: "SC Video Player"; ValueData: "Software\SCVideoPlayer\Capabilities"; Flags: uninsdeletevalue

[Run]
Filename: "{app}\SCVideoPlayer.exe"; Description: "Launch SC Video Player"; Flags: nowait postinstall skipifsilent
