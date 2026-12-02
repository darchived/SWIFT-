; SWIFT 3.4.0 Windows PC & Multi-Phone Companion Installer Script (Inno Setup 6+)

#define MyAppName "SWIFT Companion"
#define MyAppVersion "3.4.0"
#define MyAppPublisher "St3rLight · Akalali Devs"
#define MyAppExeName "SwiftCompanion.exe"

[Setup]
AppId={{7E8E6E44-7F31-4E53-A19D-3D5C13083A30}
AppName={#MyAppName}
AppVersion={#MyAppVersion}
AppPublisher={#MyAppPublisher}
DefaultDirName={autopf}\SWIFTCompanion
DisableProgramGroupPage=yes
OutputDir=..\dist
OutputBaseFilename=SwiftCompanionSetup-{#MyAppVersion}
SetupIconFile=..\Assets\swift.ico
Compression=lzma2
SolidCompression=yes
WizardStyle=modern
ArchitecturesInstallIn64BitMode=x64compatible

[Languages]
Name: "english"; MessagesFile: "compiler:Default.isl"

[Tasks]
Name: "desktopicon"; Description: "{cm:CreateDesktopIcon}"; GroupDescription: "{cm:AdditionalIcons}"; Flags: unchecked

[Files]
Source: "..\publish\win-x64\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs createallsubdirs

[Icons]
Name: "{autoprograms}\{#MyAppName}"; Filename: "{app}\{#MyAppExeName}"
Name: "{autodesktop}\{#MyAppName}"; Filename: "{app}\{#MyAppExeName}"; Tasks: desktopicon

[Run]
Filename: "{app}\{#MyAppExeName}"; Description: "{cm:LaunchProgram,{#StringChange(MyAppName, '&', '&&')}}"; Flags: nowait postinstall skipifsilent
