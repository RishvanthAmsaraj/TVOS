# Shows TV OS to the TVs in your home, on Windows without Python: any TV with a web browser can open it. Only the files in the "web" folder
# are given out, read only, and only while this window is open. Windows may ask once whether to allow it on your (private) network.
# powershell -File serve.ps1 -Port 9000 -On 127.0.0.1   another port; for this computer only
param([int]$Port = 8090, [string]$On = '0.0.0.0')
$web = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..\web')) + '\'
$types = @{ '.html' = 'text/html; charset=utf-8'; '.js' = 'text/javascript; charset=utf-8'; '.css' = 'text/css; charset=utf-8'; '.png' = 'image/png'; '.jpg' = 'image/jpeg'; '.mp4' = 'video/mp4'; '.wav' = 'audio/wav'; '.txt' = 'text/plain; charset=utf-8' }
# this computer's address in your home (nothing is sent: it only asks which way out it would take)
$me = try { $u = New-Object Net.Sockets.UdpClient; $u.Connect('192.0.2.1', 9); $u.Client.LocalEndPoint.Address.ToString(); $u.Close() } catch { $null }
if (-not $me -or $On -ne '0.0.0.0') { $me = '127.0.0.1' }

$job = {
    param($client, $web, $types)
    try {
        $client.ReceiveTimeout = 15000; $client.SendTimeout = 30000
        $s = $client.GetStream(); $r = New-Object IO.StreamReader($s, [Text.Encoding]::ASCII)
        while ($line = $r.ReadLine()) {
            $range = $null; $close = $false
            while ($h = $r.ReadLine()) { if ($h -match '^Range:\s*bytes=(\d+)-(\d*)') { $range = @($Matches[1], $Matches[2]) } elseif ($h -match '^Connection:\s*close') { $close = $true } }
            $part = $line -split ' '; $name = [Uri]::UnescapeDataString(($part[1] -split '\?')[0]).TrimStart('/'); if (-not $name) { $name = 'index.html' }
            $file = try { [IO.Path]::GetFullPath((Join-Path $web $name)) } catch { '' }; $status = '200 OK'; $extra = ''
            if ($part[0] -notin 'GET', 'HEAD') { $status = '405 Method Not Allowed'; $body = [byte[]]@() }
            elseif (-not $file.StartsWith($web, [StringComparison]::OrdinalIgnoreCase) -or -not [IO.File]::Exists($file)) { $status = '404 Not Found'; $body = [Text.Encoding]::ASCII.GetBytes('Not here') }
            else {
                $body = [IO.File]::ReadAllBytes($file)
                if ($range) {
                    $a = [long]$range[0]; $b = if ($range[1]) { [math]::Min([long]$range[1], $body.Length - 1) } else { $body.Length - 1 }
                    if ($a -le $b) { $status = '206 Partial Content'; $extra = "Content-Range: bytes $a-$b/$($body.Length)`r`n"; $cut = New-Object byte[] ($b - $a + 1); [Array]::Copy($body, $a, $cut, 0, $cut.Length); $body = $cut }
                }
            }
            $type = $types[[IO.Path]::GetExtension($file).ToLower()]; if (-not $type) { $type = 'application/octet-stream' }
            $head = [Text.Encoding]::ASCII.GetBytes("HTTP/1.1 $status`r`nContent-Type: $type`r`nContent-Length: $($body.Length)`r`nAccept-Ranges: bytes`r`n${extra}Connection: $(if ($close) { 'close' } else { 'keep-alive' })`r`n`r`n")
            $s.Write($head, 0, $head.Length); if ($part[0] -ne 'HEAD') { $s.Write($body, 0, $body.Length) }; $s.Flush()
            if ($close) { break }
        }
    } catch { } finally { $client.Close() }
}
$pool = [RunspaceFactory]::CreateRunspacePool(1, 12); $pool.Open()
$listen = New-Object Net.Sockets.TcpListener([Net.IPAddress]::Parse($On), $Port)
try { $listen.Start() } catch { Write-Host "`n  Port $Port is in use. Try: powershell -File serve.ps1 -Port 9000`n"; Read-Host '  Enter closes this window'; exit 1 }
Write-Host "`n  TV OS is being shown to your home.`n`n  On the TV: open its web browser and go to`n`n      http://${me}:$Port`n`n  Leave this window open. Closing it ends it.`n"
try {
    while ($true) {
        while (-not $listen.Pending()) { Start-Sleep -Milliseconds 25 }
        $p = [PowerShell]::Create(); $p.RunspacePool = $pool; [void]$p.AddScript($job).AddArgument($listen.AcceptTcpClient()).AddArgument($web).AddArgument($types); [void]$p.BeginInvoke()
    }
} finally { $listen.Stop() }
