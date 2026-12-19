$ErrorActionPreference = 'Stop'
$pages = gh api 'repos/201SAndvic/Echo/releases?per_page=100' --paginate --slurp
if ($LASTEXITCODE -ne 0) { throw '无法读取 Echo 的 GitHub 发布记录' }
$releases = (ConvertFrom-Json -InputObject ($pages -join "`n") -NoEnumerate) |
    ForEach-Object { $_ } |
    Where-Object { !$_.draft -and !$_.prerelease -and $_.tag_name -match '^v(\d{4}\.\d{2}\.\d{2})(?:-r[0-9]+)?$' } |
    Sort-Object { [DateTimeOffset]$_.published_at } -Descending
if (!$releases) { throw '未找到 Echo 正式发布记录' }

$sections = foreach ($release in $releases) {
    $version = $release.tag_name.Substring(1)
    $date = $version.Substring(0, 10).Replace('.', '-')
    $body = ($release.body -replace "\r\n?", "`n").Trim()
    "## $version · $date`n`n$body"
}
$output = Join-Path $PSScriptRoot '../docs/Echo更新.md'
$content = "# Echo 更新日志`n`n" + ($sections -join "`n`n") + "`n"
[IO.File]::WriteAllText($output, $content, [Text.UTF8Encoding]::new($false))
