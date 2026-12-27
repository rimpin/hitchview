# Builds HitchView.apk with the Android build-tools (no Gradle).
$ErrorActionPreference = 'Stop'
$sdk = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { "$env:USERPROFILE\android-sdk" }
$bt = "$sdk\build-tools\34.0.0"
$jar = "$sdk\platforms\android-34\android.jar"
$out = "$PSScriptRoot\build"
Remove-Item -Recurse -Force $out -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force "$out\classes", "$out\dex" | Out-Null

& "$bt\aapt2.exe" compile --dir "$PSScriptRoot\res" -o "$out\res.zip"
if ($LASTEXITCODE) { throw 'aapt2 compile failed' }
& "$bt\aapt2.exe" link -o "$out\app.apk" -I $jar --manifest "$PSScriptRoot\AndroidManifest.xml" "$out\res.zip"
if ($LASTEXITCODE) { throw 'aapt2 link failed' }

$srcs = @(Get-ChildItem "$PSScriptRoot\src" -Recurse -Filter *.java | ForEach-Object FullName)
& javac -encoding UTF-8 -source 8 -target 8 -nowarn '-Xlint:-options' -classpath $jar -d "$out\classes" @srcs
if ($LASTEXITCODE) { throw 'javac failed' }
$classes = @(Get-ChildItem "$out\classes" -Recurse -Filter *.class | ForEach-Object FullName)
& java -cp "$bt\lib\d8.jar" com.android.tools.r8.D8 --release --min-api 29 --lib $jar --output "$out\dex" @classes
if ($LASTEXITCODE) { throw 'd8 failed' }

Add-Type -AssemblyName System.IO.Compression, System.IO.Compression.FileSystem
$z = [IO.Compression.ZipFile]::Open("$out\app.apk", 'Update')
[IO.Compression.ZipFileExtensions]::CreateEntryFromFile($z, "$out\dex\classes.dex", 'classes.dex') | Out-Null
$z.Dispose()
& "$bt\zipalign.exe" -f 4 "$out\app.apk" "$out\aligned.apk"
if ($LASTEXITCODE) { throw 'zipalign failed' }

# Signed with this PC's Android debug key: updates must use the same key.
& java -jar "$bt\lib\apksigner.jar" sign --ks "$env:USERPROFILE\.android\debug.keystore" --ks-pass pass:android --out "$PSScriptRoot\HitchView.apk" "$out\aligned.apk"
if ($LASTEXITCODE) { throw 'apksigner failed' }
"Built $PSScriptRoot\HitchView.apk"
