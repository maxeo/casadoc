# Fa scrivere a Word, Excel e PowerPoint veri dei documenti difficili, coi dati inventati qui sotto, e per Excel e PowerPoint anche il
# PDF con cui confrontare il lettore (quello di Word senza finestra si blocca: si salva a mano): powershell -File office.ps1 <cartella> [Word|Excel|PowerPoint]. Gli altri casi, senza Office, sono in src/cases.
param([Parameter(Mandatory)][string]$Out, [string[]]$Only = @('Word', 'Excel', 'PowerPoint'))
$ErrorActionPreference = 'Stop'
# Excel vuole formule e formati nella lingua di chi lo chiama: così valgono ovunque quelli inglesi
function Set-Cell($range, [string]$property, $value) { [void][__ComObject].InvokeMember($property, 'SetProperty', $null, $range, @($value), [cultureinfo]'en-US') }
$Out = (New-Item -ItemType Directory -Force $Out).FullName
Add-Type -AssemblyName System.Drawing
$picture = Join-Path $Out 'picture.png'
$b = New-Object Drawing.Bitmap 320, 200
$g = [Drawing.Graphics]::FromImage($b)
$g.Clear([Drawing.Color]::SteelBlue)
$g.FillEllipse([Drawing.Brushes]::Gold, 90, 30, 140, 140)
$b.Save($picture); $g.Dispose(); $b.Dispose()

function Write-WordCase {
    $word = New-Object -ComObject Word.Application
    try {
        $word.Visible = $false; $word.DisplayAlerts = 0
        $d = $word.Documents.Add()
        $d.TrackRevisions = $false
        $s = $word.Selection
        function Add-Line([string]$text, [int]$style = -1) { $s.Style = $d.Styles.Item($style); $s.TypeText($text); $s.TypeParagraph() }
        Add-Line 'Relazione inventata' -63
        Add-Line 'Capitolo primo' -2
        Add-Line 'Un paragrafo con una nota a pie'' di pagina e una di chiusura.'
        $r = $d.Paragraphs.Item(3).Range
        [void]$d.Footnotes.Add($d.Range($r.Start + 14, $r.Start + 14), [ref]' ', [ref]'Nota inventata a pie'' di pagina.')
        [void]$d.Endnotes.Add($d.Range($r.End - 1, $r.End - 1), [ref]' ', [ref]'Nota inventata di chiusura.')
        [void]$s.EndKey(6)
        # elenco a tre livelli
        Add-Line 'Elenco' -3
        $from = $s.Start
        foreach ($t in 'Primo', 'Primo dentro', 'Ancora dentro', 'Secondo dentro', 'Secondo') { $s.TypeText($t); $s.TypeParagraph() }
        $list = $d.Range($from, $s.Start - 1)
        $list.ListFormat.ApplyListTemplate($word.ListGalleries.Item(3).ListTemplates.Item(2))
        $list.Paragraphs.Item(2).Range.ListFormat.ListLevelNumber = 2
        $list.Paragraphs.Item(3).Range.ListFormat.ListLevelNumber = 3
        $list.Paragraphs.Item(4).Range.ListFormat.ListLevelNumber = 2
        [void]$s.EndKey(6); $s.Range.ListFormat.RemoveNumbers()
        # tabella dentro una tabella dentro una tabella, con celle unite
        Add-Line 'Tabelle annidate' -2
        $t = $d.Tables.Add($s.Range, 4, 3); $t.Style = $d.Styles.Item(-155)
        foreach ($i in 1..4) { foreach ($j in 1..3) { $t.Cell($i, $j).Range.Text = "Cella $i.$j" } }
        $t.Rows.Item(1).Shading.BackgroundPatternColor = 0xE6C8A0
        $t.Cell(1, 1).Merge($t.Cell(1, 2))
        $t.Cell(3, 3).Merge($t.Cell(4, 3))
        $in = $d.Tables.Item(1).Cell(2, 2).Range; $in.Text = ''
        $n = $d.Tables.Add($in, 2, 2); $n.Style = $d.Styles.Item(-155)
        foreach ($i in 1..2) { foreach ($j in 1..2) { $n.Cell($i, $j).Range.Text = "Dentro $i.$j" } }
        $in = $n.Cell(2, 2).Range; $in.Text = ''
        $n2 = $d.Tables.Add($in, 1, 2); $n2.Style = $d.Styles.Item(-155)
        $n2.Cell(1, 1).Range.Text = 'fondo a'; $n2.Cell(1, 2).Range.Text = 'fondo b'
        [void]$s.EndKey(6); $s.TypeParagraph()
        # immagini: col testo intorno, dietro il testo, e una casella
        Add-Line 'Immagini ancorate' -2
        $anchor = $s.Range
        Add-Line ('Il testo gira intorno alla figura a destra, e continua per piu'' righe con parole senza importanza. ' * 6)
        $p = $d.Shapes.AddPicture($picture, $false, $true, 300, 0, 130, 82, $anchor); $p.WrapFormat.Type = 0; $p.AlternativeText = 'Un cerchio giallo'
        Add-Line 'Sotto questa riga una casella di testo, e una forma dietro le parole.'
        $x = $d.Shapes.AddTextbox(1, 20, 60, 180, 50, $s.Range); $x.TextFrame.TextRange.Text = 'Casella inventata'; $x.WrapFormat.Type = 4
        $o = $d.Shapes.AddShape(9, 260, 60, 120, 50, $s.Range); $o.WrapFormat.Type = 5; $o.Fill.ForeColor.RGB = 0x99E6FF
        Add-Line ('Parole sopra la forma. ' * 12)
        # formula, segnalibro e campo
        Add-Line 'Formula e riferimenti' -2
        $q = $s.Range; $q.Text = 'x=(-b±√(b^2-4ac))/2a'; [void]$d.OMaths.Add($q); $d.OMaths.Item(1).BuildUp()
        [void]$s.EndKey(6); $s.TypeParagraph()
        # colonne: una sezione sua
        $s.InsertBreak(3); $s.PageSetup.TextColumns.SetCount(3); $s.PageSetup.TextColumns.LineBetween = -1
        foreach ($i in 1..6) { Add-Line "Colonna, paragrafo ${i}: testo che riempie una colonna stretta e poi passa a quella accanto senza fermarsi." }
        $s.InsertBreak(2); $s.PageSetup.TextColumns.SetCount(1); $s.PageSetup.Orientation = 1
        Add-Line 'Pagina orizzontale' -2
        # revisioni
        Add-Line 'Questa frase era giusta e adesso cambia.'
        $d.TrackRevisions = $true
        $c = $d.Paragraphs.Item($d.Paragraphs.Count - 1).Range
        $f = $c.Find; [void]$f.Execute('giusta'); $c.Text = 'corretta'
        [void]$s.EndKey(6); $s.TypeText('Riga aggiunta da una revisione.'); $s.TypeParagraph()
        $d.TrackRevisions = $false
        # intestazioni diverse fra prima pagina e altre, coi numeri
        $sec = $d.Sections.Item(1); $sec.PageSetup.DifferentFirstPageHeaderFooter = -1
        $sec.Headers.Item(2).Range.Text = 'Intestazione della prima pagina'
        $sec.Headers.Item(1).Range.Text = 'Intestazione delle altre'
        $foot = $sec.Footers.Item(1).Range; $foot.Text = 'Pagina '; $foot.Collapse(0); [void]$d.Fields.Add($foot, 33)
        # indice in testa
        $top = $d.Range(0, 0); $top.InsertParagraphBefore(); $top = $d.Range(0, 0)
        [void]$d.TablesOfContents.Add($top, $true, 1, 2)
        $d.RemovePersonalInformation = $true
        foreach ($k in @(16, 'docx'), @(0, 'doc'), @(6, 'rtf'), @(23, 'odt')) { $d.SaveAs2([ref](Join-Path $Out "word.$($k[1])"), [ref]$k[0]) }
        $d.Close([ref]0)
    } finally { $word.Quit([ref]0) }
}

function Write-ExcelCase {
    $excel = New-Object -ComObject Excel.Application
    try {
        $excel.Visible = $false; $excel.DisplayAlerts = $false
        $w = $excel.Workbooks.Add()
        while ($w.Worksheets.Count -lt 3) { [void]$w.Worksheets.Add() }
        $s = $w.Worksheets.Item(1); $s.Name = 'Vendite'
        $s.Range('A1:F1').Merge(); $s.Range('A1').Value2 = 'Vendite inventate'; $s.Range('A1').HorizontalAlignment = -4108; $s.Range('A1').Font.Size = 16
        $i = 1; foreach ($h in 'Data', 'Articolo', 'Pezzi', 'Prezzo', 'Totale', 'Quota') { $s.Cells.Item(2, $i++).Value2 = $h }
        foreach ($r in 3..22) {
            Set-Cell $s.Cells.Item($r, 1) 'Formula' "$(46000 + $r * 3)"; $s.Cells.Item($r, 2).Value2 = "Articolo $($r - 2)"; Set-Cell $s.Cells.Item($r, 3) 'Formula' "$(($r * 37) % 50 - 5)"
            Set-Cell $s.Cells.Item($r, 4) 'Formula' "$(1.25 * $r)"; Set-Cell $s.Cells.Item($r, 5) 'Formula' "=C$r*D$r"; Set-Cell $s.Cells.Item($r, 6) 'Formula' "=E$r/SUM(`$E`$3:`$E`$22)"
        }
        Set-Cell $s.Range('A3:A22') 'NumberFormat' 'ddd d mmmm yyyy'; Set-Cell $s.Range('D3:E22') 'NumberFormat' '#,##0.00 [$€-410];[Red]-#,##0.00 [$€-410]'; Set-Cell $s.Range('F3:F22') 'NumberFormat' '0.0%'
        $s.Range('A23').Value2 = 'Totale'; Set-Cell $s.Range('E23') 'Formula' '=SUM(E3:E22)'; Set-Cell $s.Range('G3') 'Formula' '=IFERROR(VLOOKUP("Articolo 5",B3:E22,4,FALSE),"no")'; Set-Cell $s.Range('G4') 'Formula' '=1/0'
        [void]$s.Range('C3:C22').FormatConditions.AddColorScale(3)
        [void]$s.Range('E3:E22').FormatConditions.AddDatabar()
        [void]$s.Range('D3:D22').FormatConditions.AddIconSetCondition()
        $c = $s.Range('B3:B22').FormatConditions.Add(2, 0, '=$C3>30'); $c.Interior.Color = 0x99FFCC; $c.Font.Bold = $true
        $c = $s.Range('F3:F22').FormatConditions.AddTop10(); $c.Rank = 3; $c.Interior.Color = 0x99CCFF
        $s.Activate(); $excel.ActiveWindow.SplitColumn = 2; $excel.ActiveWindow.SplitRow = 2; $excel.ActiveWindow.FreezePanes = $true
        [void]$s.Range('C5').AddComment('Nota inventata'); $s.Rows.Item(8).Hidden = $true
        $s.Range('H3').Value2 = "Testo lungo`nsu due righe"; $s.Range('H3').WrapText = $true; $s.Range('H5').Value2 = 'Inclinato'; $s.Range('H5').Orientation = 45
        [void]$s.Columns.Item(1).AutoFit(); [void]$s.Columns.Item(5).AutoFit()
        $k = $s.Shapes.AddChart2(201, 51, 520, 120, 320, 200).Chart; $k.SetSourceData($s.Range('B2:C12'))
        $f = $w.Worksheets.Item(2); $f.Name = 'Formati'
        $r = 1
        foreach ($p in @(0.125, '# ?/?'), @(1234567.891, '0.00E+00'), @(46000.75, 'dd/mm/yyyy hh:mm'), @(1.5, '[h]:mm:ss'), @(0.5, 'h:mm AM/PM'), @(-12.5, '0.0;(0.0)'), @(1234567, '#,##0,"k"'), @(5, '"n. "000'), @(-3, '[Blue]0;[Magenta]-0'), @(1234.5, '_-* #,##0.00_-'), @(46000, 'mmm-yy'), @(0, '0;-0;"zero"')) {
            $f.Cells.Item($r, 1).Value2 = "'$($p[1])"; Set-Cell $f.Cells.Item($r, 2) 'Formula' "$($p[0])"; Set-Cell $f.Cells.Item($r, 2) 'NumberFormat' $p[1]; Set-Cell $f.Cells.Item($r, 3) 'Formula' "=TEXT(B$r,A$r)"; $r++
        }
        [void]$f.Columns.Item(2).AutoFit(); $f.Columns.Item(1).ColumnWidth = 22; $f.Columns.Item(3).ColumnWidth = 22
        $t = $w.Worksheets.Item(3); $t.Name = 'Tabella'
        foreach ($r in 1..12) { foreach ($j in 1..4) { if ($r -eq 1) { $t.Cells.Item($r, $j).Value2 = "Campo $j" } else { $t.Cells.Item($r, $j).Value2 = [double]($r * $j) } } }
        $l = $t.ListObjects.Add(1, $t.Range('A1:D12'), $null, 1); $l.TableStyle = 'TableStyleMedium9'; $l.ShowTotals = $true
        $s.Activate()
        $w.RemovePersonalInformation = $true
        $w.SaveAs((Join-Path $Out 'excel.xlsx'), 51); $w.ExportAsFixedFormat(0, (Join-Path $Out 'excel.pdf'))
        $w.SaveAs((Join-Path $Out 'excel.xls'), 56); $w.SaveAs((Join-Path $Out 'excel.ods'), 60)
        $w.Close($false)
    } finally { $excel.Quit() }
}

# certe versioni senza finestra non lasciano scrivere negli schemi: resta il testo di prova di Office
function Set-Node($shape, [int]$n, [string]$text) { try { $shape.SmartArt.AllNodes.Item($n).TextFrame2.TextRange.Text = $text } catch { } }

function Write-PowerPointCase {
    $open = @(Get-Process powerpnt -ErrorAction SilentlyContinue).Count
    $point = New-Object -ComObject PowerPoint.Application
    # senza finestra PowerPoint non dà i suoi schemi: glieli presta Excel, che ha gli stessi
    $lender = New-Object -ComObject Excel.Application; [void]$lender.Workbooks.Add(); $layouts = $lender.SmartArtLayouts
    try {
        $p = $point.Presentations.Add(0)
        $s = $p.Slides.Add(1, 1); $s.Shapes.Item(1).TextFrame.TextRange.Text = 'Presentazione inventata'; $s.Shapes.Item(2).TextFrame.TextRange.Text = 'Schemi, gruppi, tabelle, grafici'
        $s = $p.Slides.Add(2, 2); $s.Shapes.Item(1).TextFrame.TextRange.Text = 'Elenco a livelli'
        $x = $s.Shapes.Item(2).TextFrame.TextRange; $x.Text = "Primo`rDentro`rAncora dentro`rSecondo"; $x.Paragraphs(2).IndentLevel = 2; $x.Paragraphs(3).IndentLevel = 3
        $s = $p.Slides.Add(3, 11); $s.Shapes.Item(1).TextFrame.TextRange.Text = 'Schemi'
        $a = $s.Shapes.AddSmartArt($layouts.Item(1), 40, 130, 420, 330); $n = 1
        foreach ($t in 'Uno', 'Due', 'Tre', 'Quattro', 'Cinque') { if ($n -le $a.SmartArt.AllNodes.Count) { Set-Node $a $n $t; $n++ } }
        $a = $s.Shapes.AddSmartArt(($layouts | Where-Object { $_.Id -like '*orgChart1' } | Select-Object -First 1), 480, 130, 420, 330); $n = 1
        foreach ($t in 'Capo', 'Aiuto', 'Reparto A', 'Reparto B', 'Reparto C') { if ($n -le $a.SmartArt.AllNodes.Count) { Set-Node $a $n $t; $n++ } }
        $s = $p.Slides.Add(4, 11); $s.Shapes.Item(1).TextFrame.TextRange.Text = 'Gruppi, frecce e trasparenze'
        $r = $s.Shapes.AddShape(1, 60, 150, 160, 90); $r.TextFrame.TextRange.Text = 'Riquadro'; $e = $s.Shapes.AddShape(9, 300, 150, 160, 90); $e.Fill.ForeColor.RGB = 0x3399FF; $e.Fill.Transparency = 0.4
        $c = $s.Shapes.AddConnector(3, 0, 0, 10, 10); $c.ConnectorFormat.BeginConnect($r, 4); $c.ConnectorFormat.EndConnect($e, 3); $c.Line.EndArrowheadStyle = 2; $c.Line.Weight = 3
        $group = $s.Shapes.Range(@($r.Name, $e.Name, $c.Name)).Group(); $group.Rotation = 12
        $i = $s.Shapes.AddPicture($picture, 0, -1, 560, 140, 240, 150); $i.PictureFormat.CropLeft = 40; $i.Shadow.Visible = -1; $i.Rotation = -8
        $h = $s.Shapes.AddShape(92, 100, 320, 120, 120); $h.Fill.TwoColorGradient(1, 1); $h.Flip(1)
        $w = $s.Shapes.AddTextEffect(20, 'Scritta', 'Arial', 40, 0, 0, 350, 360)
        $s = $p.Slides.Add(5, 11); $s.Shapes.Item(1).TextFrame.TextRange.Text = 'Tabella'
        $t = $s.Shapes.AddTable(5, 4, 60, 140, 780, 260).Table
        foreach ($r in 1..5) { foreach ($j in 1..4) { $t.Cell($r, $j).Shape.TextFrame.TextRange.Text = "Cella $r.$j" } }
        $t.Cell(1, 1).Merge($t.Cell(1, 2)); $t.Cell(3, 4).Merge($t.Cell(5, 4))
        $n = 6 # neanche i grafici si possono creare senza finestra, in certe versioni
        foreach ($kind in @(51, 'Colonne'), @(4, 'Linee'), @(5, 'Torta'), @(-4169, 'Dispersione')) {
            $s = $p.Slides.Add($n++, 11); $s.Shapes.Item(1).TextFrame.TextRange.Text = $kind[1]
            try { [void]$s.Shapes.AddChart2(-1, $kind[0], 60, 130, 800, 360) } catch { "Grafico saltato: $($kind[1])"; $s.Delete(); $n-- }
        }
        $s = $p.Slides.Item(2); $s.NotesPage.Shapes.Placeholders.Item(2).TextFrame.TextRange.Text = 'Nota inventata per chi parla'
        $p.RemovePersonalInformation = -1
        $p.SaveAs((Join-Path $Out 'slides.pptx'), 24); $p.SaveCopyAs((Join-Path $Out 'slides.pdf'), 32)
        $p.SaveCopyAs((Join-Path $Out 'slides.ppt'), 1); $p.SaveCopyAs((Join-Path $Out 'slides.odp'), 35)
        $p.Close()
    } finally { $lender.DisplayAlerts = $false; $lender.Quit(); if ($open -eq 0) { $point.Quit() } }
}

foreach ($app in $Only) {
    try { & "Write-${app}Case"; "$app fatto" } catch { "$app non riuscito: $_ (riga $($_.InvocationInfo.ScriptLineNumber))" }
}
