param([string]$Root=(Join-Path (Split-Path -Parent $PSScriptRoot) 'build\native-work'),[string[]]$Units=@('whisper','llama'),[string[]]$Archs=@('arm64-v8a','x86_64'),[int]$Workers=7,[switch]$BaseOnly)
$ErrorActionPreference='Stop'
$cm=Join-Path $env:ANDROID_HOME 'cmake\3.31.0\bin\cmake.exe'
$ninja=Join-Path $env:ANDROID_HOME 'cmake\3.31.0\bin\ninja.exe'
$ndk=Join-Path $env:ANDROID_HOME 'ndk\29.0.14206865'
$src=Join-Path $Root 'package'
$strip=Join-Path $ndk 'toolchains\llvm\prebuilt\windows-x86_64\bin\llvm-strip.exe'
foreach($abi in $Archs){
 $variants=if($abi -eq 'arm64-v8a' -and !$BaseOnly){'OFF','ON'}else{'OFF'}
 foreach($dot in $variants){
 foreach($unit in $Units){
  $suffix=if($dot -eq 'ON'){'_dot'}else{''}
  $b=Join-Path $Root "native-build\$abi-$unit$suffix"
  $target=if ($unit -eq 'whisper'){'tywhisper'}else{'tylang'}
  $goal=if($BaseOnly){$unit}else{$target}
  Write-Host "Building $abi $goal$suffix"
  & $cm -G Ninja -S $PSScriptRoot -B $b "-DCMAKE_MAKE_PROGRAM=$ninja" "-DCMAKE_TOOLCHAIN_FILE=$ndk\build\cmake\android.toolchain.cmake" "-DANDROID_ABI=$abi" "-DANDROID_PLATFORM=android-26" '-DANDROID_STL=c++_static' '-DCMAKE_BUILD_TYPE=Release' "-DTY_DOT=$dot" "-DUNIT=$unit" "-DSRC_DIR=$src"
  if($LASTEXITCODE){throw "CMake build setup failed for $unit"}
  & $cm --build $b --target $goal --parallel $Workers
  if($LASTEXITCODE){throw "Build failed for $abi $goal"}
  if(-not $BaseOnly){
   $dest=Join-Path (Split-Path -Parent $PSScriptRoot) "app\src\main\jniLibs\$abi"
   New-Item -ItemType Directory -Path $dest -Force | Out-Null
   if($dot -eq 'ON' -and $unit -eq 'whisper'){
    & $strip --strip-unneeded -o "$dest\libtycaps.so" "$b\libtycaps.so"
    if($LASTEXITCODE){throw 'Cannot prepare CPU dispatch library'}
   }
   & $strip --strip-unneeded -o "$dest\lib$target$suffix.so" "$b\lib$target$suffix.so"
   if($LASTEXITCODE){throw 'Cannot prepare native libraries'}
  }
  Write-Host "Completed $abi $goal$suffix"
 }
 }
}
