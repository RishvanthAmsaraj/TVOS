# Encodes a picture (3840x2160 or 1920x1080) as a short video with Windows' own encoder (Media Foundation; H.264 on the PC's graphics chip).
# One step of build_assets.py, which keeps only the video's first frame. Windows PowerShell 5.1 (not 7):
#   powershell -File encode.ps1 <picture> <out.mp4> [Mbit/s]
param([string]$Picture, [string]$Out, [int]$Mbps = 160)
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Runtime.WindowsRuntime
$null = [Windows.Storage.StorageFile, Windows.Storage, ContentType = WindowsRuntime]
$null = [Windows.Media.Editing.MediaClip, Windows.Media.Editing, ContentType = WindowsRuntime]
$null = [Windows.Media.Editing.MediaComposition, Windows.Media.Editing, ContentType = WindowsRuntime]
$null = [Windows.Media.MediaProperties.MediaEncodingProfile, Windows.Media.MediaProperties, ContentType = WindowsRuntime]
$null = [Windows.Media.Transcoding.TranscodeFailureReason, Windows.Media.Transcoding, ContentType = WindowsRuntime]
$ext = [System.WindowsRuntimeSystemExtensions].GetMethods() | Where-Object { $_.Name -eq 'AsTask' -and $_.GetParameters().Count -eq 1 }
$op = ($ext | Where-Object { $_.GetParameters()[0].ParameterType.Name -eq 'IAsyncOperation`1' })[0]
$opp = ($ext | Where-Object { $_.GetParameters()[0].ParameterType.Name -eq 'IAsyncOperationWithProgress`2' })[0]
function Wait-Op($o, [type]$t) { $k = $op.MakeGenericMethod($t).Invoke($null, @($o)); $k.Wait(); $k.Result }
$file = Wait-Op ([Windows.Storage.StorageFile]::GetFileFromPathAsync((Resolve-Path $Picture).Path)) ([Windows.Storage.StorageFile])
$clip = Wait-Op ([Windows.Media.Editing.MediaClip]::CreateFromImageFileAsync($file, [TimeSpan]::FromMilliseconds(500))) ([Windows.Media.Editing.MediaClip])
$comp = New-Object Windows.Media.Editing.MediaComposition
# (PowerShell can't call Add on this list by itself)
[System.Collections.Generic.ICollection``1].MakeGenericType([Windows.Media.Editing.MediaClip]).GetMethod('Add').Invoke($comp.Clips, @($clip)) | Out-Null
Add-Type -AssemblyName System.Drawing
$img = [System.Drawing.Image]::FromFile((Resolve-Path $Picture).Path); $big = $img.Width -ge 3840; $img.Dispose()
$prof = [Windows.Media.MediaProperties.MediaEncodingProfile]::CreateMp4($(if ($big) { [Windows.Media.MediaProperties.VideoEncodingQuality]::Uhd2160p } else { [Windows.Media.MediaProperties.VideoEncodingQuality]::HD1080p }))
$prof.Audio = $null
$prof.Video.ProfileId = 100     # High
# HD colours (BT.709: matrix, primaries, transfer, 16-235); left to itself Windows converts H.264 by the old BT.601
$put = [System.Collections.Generic.IDictionary``2].MakeGenericType([Guid], [object]).GetMethod('Add')
foreach ($kv in @(@('3e23d450-2c75-4d25-a00e-b91670d12327', 1), @('dbfbe4d7-0740-4ee0-8192-850ab0e21935', 2), @('5fb0fce9-be5c-4935-a811-ec838f8eed93', 5), @('c21b8ee5-b956-4071-8daf-325edf5cab11', 2))) {
    $put.Invoke($prof.Video.Properties, @([Guid]$kv[0], [uint32]$kv[1])) | Out-Null
}
$prof.Video.Bitrate = [uint32]($Mbps * 1000000)
$prof.Video.FrameRate.Numerator = 10; $prof.Video.FrameRate.Denominator = 1
$dir = Split-Path -Parent ([IO.Path]::GetFullPath($Out))
$folder = Wait-Op ([Windows.Storage.StorageFolder, Windows.Storage, ContentType = WindowsRuntime]::GetFolderFromPathAsync($dir)) ([Windows.Storage.StorageFolder])
$target = Wait-Op ($folder.CreateFileAsync((Split-Path -Leaf $Out), [Windows.Storage.CreationCollisionOption]::ReplaceExisting)) ([Windows.Storage.StorageFile])
$r = $comp.RenderToFileAsync($target, [Windows.Media.Editing.MediaTrimmingPreference]::Precise, $prof)
$k = $opp.MakeGenericMethod([Windows.Media.Transcoding.TranscodeFailureReason], [double]).Invoke($null, @($r))
$k.Wait()
"$($k.Result) $((Get-Item $Out).Length) bytes"
