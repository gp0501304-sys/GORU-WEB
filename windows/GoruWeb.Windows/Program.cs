using Microsoft.Web.WebView2.Core;
using Microsoft.Web.WebView2.WinForms;
using System.Drawing;
using System.Text;
using System.Text.Json;
using System.Runtime.InteropServices;

namespace GoruWeb.Windows;

internal static class Program
{
    [STAThread]
    private static void Main()
    {
        ApplicationConfiguration.Initialize();
        Application.Run(new BrowserForm());
    }
}

internal sealed class BrowserForm : Form
{
    private const int MaxTabs = 100;
    private readonly TabControl tabs = new() { Dock = DockStyle.Fill, HotTrack = true };
    private readonly TextBox address = new() { Dock = DockStyle.Fill, Font = new Font("Segoe UI", 10) };
    private readonly Label status = new() { Dock = DockStyle.Bottom, Height = 22, Text = "Ready", ForeColor = Color.DimGray };
    private readonly string profileRoot = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "GORU WEB", "Profiles");
    private int nextProfile = 1;
    private readonly string toolsRoot = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "GORU WEB", "Tools");
    private readonly System.Windows.Forms.Timer clickTimer = new() { Interval = 500 };
    private readonly List<ClickPoint> clickPoints = new();
    private int clickIndex;
    private Form? clickForm;
    [DllImport("user32.dll")] private static extern bool SetCursorPos(int x, int y);
    [DllImport("user32.dll")] private static extern void mouse_event(uint flags, uint dx, uint dy, uint data, UIntPtr extraInfo);
    private sealed class ScriptItem { public string Name { get; set; } = "Script"; public string Code { get; set; } = ""; public bool Enabled { get; set; } = true; }
    private sealed class ClickPoint { public int X { get; set; } public int Y { get; set; } public int DelayMs { get; set; } = 500; }
    private sealed class ClickSequence { public string Format { get; set; } = "GORU_WEB_AUTOCLICK"; public int Version { get; set; } = 1; public List<ClickPoint> Points { get; set; } = new(); }


    public BrowserForm()
    {
        Text = "GORU WEB";
        MinimumSize = new Size(900, 600);
        Size = new Size(1280, 820);
        StartPosition = FormStartPosition.CenterScreen;
        BackColor = Color.FromArgb(246, 248, 252);

        var toolbar = new FlowLayoutPanel
        {
            Dock = DockStyle.Top, Height = 48, Padding = new Padding(8, 7, 8, 5),
            WrapContents = false, BackColor = Color.White
        };
        AddButton(toolbar, "←", (_, _) => CurrentBrowser()?.GoBack());
        AddButton(toolbar, "→", (_, _) => CurrentBrowser()?.GoForward());
        AddButton(toolbar, "⏮ Prev Tab", (_, _) => { if (tabs.TabPages.Count > 0) tabs.SelectedIndex = (tabs.SelectedIndex - 1 + tabs.TabPages.Count) % tabs.TabPages.Count; });
        AddButton(toolbar, "Next Tab ⏭", (_, _) => { if (tabs.TabPages.Count > 0) tabs.SelectedIndex = (tabs.SelectedIndex + 1) % tabs.TabPages.Count; });
        AddButton(toolbar, "⟳", (_, _) => CurrentBrowser()?.Reload());
        AddButton(toolbar, "+ New tab", (_, _) => _ = AddTabAsync());
        AddButton(toolbar, "Clear Tab Data", async (_, _) => await ClearCurrentTabDataAsync());
        AddButton(toolbar, "Clear All Tab Data", async (_, _) => await ClearAllTabDataAsync());
        AddButton(toolbar, "JS Scripts", (_, _) => ShowScriptManager());
        AddButton(toolbar, "AUTO+", (_, _) => ShowAutoClicker());
        AddButton(toolbar, "Go", (_, _) => NavigateAddress());
        address.Width = 600;
        address.KeyDown += (_, e) => { if (e.KeyCode == Keys.Enter) { NavigateAddress(); e.SuppressKeyPress = true; } };
        toolbar.Controls.Add(address);

        Controls.Add(tabs);
        Controls.Add(status);
        Controls.Add(toolbar);
        clickTimer.Tick += ClickTimer_Tick;
        tabs.SelectedIndexChanged += (_, _) => UpdateAddress();
        Shown += async (_, _) => await AddTabAsync();
    }

    private static void AddButton(Control parent, string text, EventHandler click)
    {
        var button = new Button
        {
            Text = text, AutoSize = true, Height = 32, FlatStyle = FlatStyle.Flat,
            BackColor = Color.FromArgb(238, 243, 252), ForeColor = Color.FromArgb(30, 50, 85),
            Margin = new Padding(3, 0, 5, 0), Padding = new Padding(8, 0, 8, 0)
        };
        button.FlatAppearance.BorderSize = 0;
        button.Click += click;
        parent.Controls.Add(button);
    }

    private WebView2? CurrentBrowser() => tabs.SelectedTab?.Controls.OfType<WebView2>().FirstOrDefault();

    private async Task AddTabAsync(string? initialUrl = null)
    {
        if (tabs.TabPages.Count >= MaxTabs)
        {
            MessageBox.Show($"GORU WEB supports up to {MaxTabs} open tabs.", "Tab limit", MessageBoxButtons.OK, MessageBoxIcon.Information);
            return;
        }

        var slot = nextProfile++;
        var page = new TabPage("TAB " + slot) { BackColor = Color.White, Tag = slot };
        var view = new WebView2 { Dock = DockStyle.Fill };
        var tabMenu = new ContextMenuStrip();
        var clearThisTab = new ToolStripMenuItem("Clear This Tab Data");
        clearThisTab.Click += async (_, _) => await ClearTabDataAsync(page, view);
        tabMenu.Items.Add(clearThisTab);
        page.ContextMenuStrip = tabMenu;
        page.Controls.Add(view);
        tabs.TabPages.Add(page);
        tabs.SelectedTab = page;
        status.Text = "Starting Chromium engine…";

        try
        {
            Directory.CreateDirectory(profileRoot);
            var userData = Path.Combine(profileRoot, $"Tab-{slot:00}");
            var environment = await CoreWebView2Environment.CreateAsync(null, userData);
            await view.EnsureCoreWebView2Async(environment);
            view.CoreWebView2.DocumentTitleChanged += (_, _) =>
            {
                page.Text = "TAB " + slot;
            };
            view.CoreWebView2.SourceChanged += (_, _) =>
            {
                if (tabs.SelectedTab == page) UpdateAddress();
            };
            view.NavigationStarting += (_, _) => status.Text = "Loading…";
            view.NavigationCompleted += async (_, e) =>
            {
                status.Text = e.IsSuccess ? "Done" : $"Navigation: {e.WebErrorStatus}";
                if (e.IsSuccess && File.Exists(Path.Combine(toolsRoot, "autorun-" + slot + ".on"))) await RunEnabledScriptsAsync(slot, view);
            };
            view.CoreWebView2.Navigate(NormalizeUrl(initialUrl ?? "https://www.instagram.com/accounts/login/"));
            address.Text = initialUrl ?? "https://www.instagram.com/accounts/login/";
        }
        catch (Exception ex)
        {
            status.Text = "Browser engine could not start";
            MessageBox.Show("Unable to initialize the Chromium browser component. Make sure Microsoft Edge WebView2 Runtime is installed.\n\n" + ex.Message,
                "GORU WEB", MessageBoxButtons.OK, MessageBoxIcon.Error);
        }
    }

    private async Task ClearCurrentTabDataAsync()
    {
        var page = tabs.SelectedTab;
        var browser = CurrentBrowser();
        if (page is null || browser is null) return;
        await ClearTabDataAsync(page, browser);
    }

    private async Task ClearTabDataAsync(TabPage page, WebView2 browser)
    {
        if (browser.CoreWebView2 is null) return;
        var confirm = MessageBox.Show(
            $"Clear cookies, cache, and website storage for \"{page.Text}\"? Other tabs will not be affected.",
            "Clear tab data", MessageBoxButtons.YesNo, MessageBoxIcon.Warning);
        if (confirm != DialogResult.Yes) return;

        try
        {
            status.Text = $"Clearing data for {page.Text}…";
            await browser.CoreWebView2.Profile.ClearBrowsingDataAsync();
            browser.CoreWebView2.Reload();
            status.Text = $"Data cleared for {page.Text}";
        }
        catch (Exception ex)
        {
            status.Text = "Could not clear tab data";
            MessageBox.Show("Unable to clear this tab's browsing data.\\n\\n" + ex.Message,
                "GORU WEB", MessageBoxButtons.OK, MessageBoxIcon.Error);
        }
    }

    private async Task ClearAllTabDataAsync()
    {
        var openPages = tabs.TabPages.Cast<TabPage>()
            .Select(page => (Page: page, Browser: page.Controls.OfType<WebView2>().FirstOrDefault()))
            .Where(item => item.Browser?.CoreWebView2 is not null)
            .ToList();
        if (openPages.Count == 0) return;

        var confirm = MessageBox.Show(
            $"Clear cookies, cache, and website storage for all {openPages.Count} open tabs? This cannot be undone.",
            "Clear all tab data", MessageBoxButtons.YesNo, MessageBoxIcon.Warning);
        if (confirm != DialogResult.Yes) return;

        try
        {
            for (var i = 0; i < openPages.Count; i++)
            {
                status.Text = $"Clearing tab data… {i + 1}/{openPages.Count}";
                await openPages[i].Browser!.CoreWebView2.Profile
                    .ClearBrowsingDataAsync();
            }

            foreach (var item in openPages)
                item.Browser!.CoreWebView2.Reload();

            status.Text = $"Data cleared for all {openPages.Count} open tabs";
            MessageBox.Show($"Browsing data cleared for all {openPages.Count} open tabs.",
                "GORU WEB", MessageBoxButtons.OK, MessageBoxIcon.Information);
        }
        catch (Exception ex)
        {
            status.Text = "Could not clear all tab data";
            MessageBox.Show("Unable to clear data for every tab.\\n\\n" + ex.Message,
                "GORU WEB", MessageBoxButtons.OK, MessageBoxIcon.Error);
        }
    }


    private string ScriptPath(int slot) => Path.Combine(toolsRoot, "scripts-" + slot + ".json");
    private List<ScriptItem> LoadScripts(int slot)
    {
        try { Directory.CreateDirectory(toolsRoot); return File.Exists(ScriptPath(slot)) ? JsonSerializer.Deserialize<List<ScriptItem>>(File.ReadAllText(ScriptPath(slot))) ?? new() : new(); }
        catch { return new(); }
    }
    private void SaveScripts(int slot, List<ScriptItem> scripts)
    {
        Directory.CreateDirectory(toolsRoot);
        File.WriteAllText(ScriptPath(slot), JsonSerializer.Serialize(scripts, new JsonSerializerOptions { WriteIndented = true }));
    }
    private async Task RunEnabledScriptsAsync(int slot, WebView2 view)
    {
        foreach (var script in LoadScripts(slot).Where(x => x.Enabled && !string.IsNullOrWhiteSpace(x.Code)))
            await view.ExecuteScriptAsync(script.Code);
    }
    private void ShowScriptManager()
    {
        if (tabs.SelectedTab?.Tag is not int slot || CurrentBrowser() is not WebView2 web || web.CoreWebView2 is null) return;
        var scripts = LoadScripts(slot);
        using var d = new Form { Text = "TAB " + (tabs.SelectedIndex + 1) + " - JavaScript Manager", Size = new Size(760, 540), StartPosition = FormStartPosition.CenterParent };
        var list = new ListView { Dock = DockStyle.Fill, View = View.Details, CheckBoxes = true, FullRowSelect = true };
        list.Columns.Add("Script name", 180); list.Columns.Add("Code preview", 500);
        void RefreshList()
        {
            list.Items.Clear();
            foreach (var s in scripts) { var it = new ListViewItem(s.Name) { Checked = s.Enabled, Tag = s }; it.SubItems.Add(s.Code.Replace("\r", " ").Replace("\n", " ")); list.Items.Add(it); }
        }
        void Save() { foreach (ListViewItem it in list.Items) ((ScriptItem)it.Tag!).Enabled = it.Checked; SaveScripts(slot, scripts); }
        void Edit(ScriptItem? existing)
        {
            var name = new TextBox { Text = existing?.Name ?? "New script", Dock = DockStyle.Top };
            var code = new TextBox { Text = existing?.Code ?? "", Multiline = true, AcceptsTab = true, ScrollBars = ScrollBars.Both, Dock = DockStyle.Fill, Font = new Font("Consolas", 10) };
            using var ed = new Form { Text = "JavaScript editor", Size = new Size(680, 460), StartPosition = FormStartPosition.CenterParent };
            var panel = new TableLayoutPanel { Dock = DockStyle.Fill, Padding = new Padding(10), RowCount = 3, ColumnCount = 1 };
            panel.RowStyles.Add(new RowStyle(SizeType.Absolute, 34)); panel.RowStyles.Add(new RowStyle(SizeType.Percent, 100)); panel.RowStyles.Add(new RowStyle(SizeType.Absolute, 42));
            panel.Controls.Add(name, 0, 0); panel.Controls.Add(code, 0, 1);
            var save = new Button { Text = "SAVE", DialogResult = DialogResult.OK, Width = 100 }; panel.Controls.Add(save, 0, 2); ed.Controls.Add(panel); ed.AcceptButton = save;
            if (ed.ShowDialog(d) != DialogResult.OK || string.IsNullOrWhiteSpace(name.Text) || string.IsNullOrWhiteSpace(code.Text)) return;
            if (existing == null) scripts.Add(new ScriptItem { Name = name.Text.Trim(), Code = code.Text });
            else { existing.Name = name.Text.Trim(); existing.Code = code.Text; }
            Save(); RefreshList();
        }
        var actions = new FlowLayoutPanel { Dock = DockStyle.Bottom, Height = 48 };
        void Add(string label, Action action) { var b = new Button { Text = label, AutoSize = true, Height = 34 }; b.Click += (_, _) => action(); actions.Controls.Add(b); }
        Add("+ ADD", () => Edit(null));
        Add("EDIT", () => { if (list.SelectedItems.Count > 0) Edit((ScriptItem)list.SelectedItems[0].Tag!); });
        Add("DELETE", () => { if (list.SelectedItems.Count > 0) { scripts.Remove((ScriptItem)list.SelectedItems[0].Tag!); Save(); RefreshList(); } });
        Add("RUN SELECTED", async () => { if (list.SelectedItems.Count == 0) return; var s = (ScriptItem)list.SelectedItems[0].Tag!; if (s.Enabled) await web.ExecuteScriptAsync(s.Code); });
        Add("RUN ENABLED", async () => { Save(); await RunEnabledScriptsAsync(slot, web); });
        var auto = new CheckBox { Text = "Autorun enabled scripts after every page load", Dock = DockStyle.Bottom, Height = 30, Checked = File.Exists(Path.Combine(toolsRoot, "autorun-" + slot + ".on")) };
        auto.CheckedChanged += (_, _) => { Directory.CreateDirectory(toolsRoot); var p = Path.Combine(toolsRoot, "autorun-" + slot + ".on"); if (auto.Checked) File.WriteAllText(p, "1"); else if (File.Exists(p)) File.Delete(p); };
        list.ItemChecked += (_, _) => { if (d.Visible) Save(); };
        list.DoubleClick += async (_, _) => { if (list.SelectedItems.Count > 0) { var s = (ScriptItem)list.SelectedItems[0].Tag!; if (s.Enabled) await web.ExecuteScriptAsync(s.Code); } };
        RefreshList(); d.Controls.Add(list); d.Controls.Add(actions); d.Controls.Add(auto); d.ShowDialog(this);
    }
    private void ShowAutoClicker()
    {
        if (clickForm is { IsDisposed: false }) { clickForm.Activate(); return; }
        var d = new Form { Text = "GORU WEB AUTO+", Size = new Size(450, 410), MinimumSize = new Size(420, 360), TopMost = true, StartPosition = FormStartPosition.CenterScreen, FormBorderStyle = FormBorderStyle.SizableToolWindow };
        clickForm = d;
        var help = new Label { Text = "Move mouse to target and add its screen position. Sequence repeats until STOP.", Dock = DockStyle.Top, Height = 42, Padding = new Padding(8) };
        var list = new ListView { Dock = DockStyle.Fill, View = View.Details, FullRowSelect = true };
        list.Columns.Add("#", 40); list.Columns.Add("X", 90); list.Columns.Add("Y", 90); list.Columns.Add("Delay (ms)", 120);
        void RefreshList() { list.Items.Clear(); for (int i = 0; i < clickPoints.Count; i++) { var p = clickPoints[i]; list.Items.Add(new ListViewItem(new[] { (i + 1).ToString(), p.X.ToString(), p.Y.ToString(), p.DelayMs.ToString() })); } }
        var buttons = new FlowLayoutPanel { Dock = DockStyle.Bottom, Height = 112, Padding = new Padding(5) };
        void Add(string label, Action action) { var b = new Button { Text = label, AutoSize = true, Height = 32 }; b.Click += (_, _) => action(); buttons.Controls.Add(b); }
        Add("ADD POSITION", () => { var p = Cursor.Position; clickPoints.Add(new ClickPoint { X = p.X, Y = p.Y, DelayMs = 500 }); RefreshList(); });
        Add("EDIT DELAY", () => { if (list.SelectedIndices.Count == 0) return; var i = list.SelectedIndices[0]; using var edit = new Form { Text = "Delay (milliseconds)", Size = new Size(260, 130), StartPosition = FormStartPosition.CenterParent }; var n = new NumericUpDown { Minimum = 50, Maximum = 60000, Increment = 50, Value = clickPoints[i].DelayMs, Dock = DockStyle.Top }; var ok = new Button { Text = "SAVE", DialogResult = DialogResult.OK, Dock = DockStyle.Bottom }; edit.Controls.Add(n); edit.Controls.Add(ok); if (edit.ShowDialog(d) == DialogResult.OK) { clickPoints[i].DelayMs = (int)n.Value; RefreshList(); } });
        Add("REMOVE", () => { if (list.SelectedIndices.Count > 0) { clickPoints.RemoveAt(list.SelectedIndices[0]); RefreshList(); } });
        Add("START", () => { if (clickPoints.Count == 0) { MessageBox.Show("Add at least one point."); return; } clickIndex = 0; clickTimer.Interval = clickPoints[0].DelayMs; clickTimer.Start(); help.Text = "AUTO+ RUNNING - repeating sequence. Press STOP to end."; });
        Add("STOP", () => { clickTimer.Stop(); help.Text = "Stopped."; });
        Add("SAVE JSON", SaveClickSequence);
        Add("IMPORT JSON", () => ImportClickSequence(RefreshList));
        Add("CLEAR", () => { clickTimer.Stop(); clickPoints.Clear(); RefreshList(); });
        Add("CLOSE", () => d.Close());
        RefreshList(); d.Controls.Add(list); d.Controls.Add(buttons); d.Controls.Add(help);
        d.FormClosed += (_, _) => { clickTimer.Stop(); clickForm = null; };
        d.Show(this);
    }
    private void SaveClickSequence()
    {
        if (clickPoints.Count == 0) { MessageBox.Show("Add click points first."); return; }
        using var save = new SaveFileDialog { Filter = "GORU WEB click sequence (*.json)|*.json", FileName = "goru-autoclick-script.json" };
        if (save.ShowDialog(this) == DialogResult.OK) File.WriteAllText(save.FileName, JsonSerializer.Serialize(new ClickSequence { Points = clickPoints }, new JsonSerializerOptions { WriteIndented = true }));
    }
    private void ImportClickSequence(Action refresh)
    {
        using var open = new OpenFileDialog { Filter = "JSON files (*.json)|*.json" };
        if (open.ShowDialog(this) != DialogResult.OK) return;
        try
        {
            var sequence = JsonSerializer.Deserialize<ClickSequence>(File.ReadAllText(open.FileName));
            if (sequence == null || sequence.Format != "GORU_WEB_AUTOCLICK" || sequence.Version != 1 || sequence.Points.Count == 0) throw new InvalidDataException("Unsupported or empty sequence.");
            clickPoints.Clear(); clickPoints.AddRange(sequence.Points.Select(p => new ClickPoint { X = p.X, Y = p.Y, DelayMs = Math.Clamp(p.DelayMs, 50, 60000) })); refresh();
        }
        catch (Exception ex) { MessageBox.Show("Import failed: " + ex.Message); }
    }
    private void ClickTimer_Tick(object? sender, EventArgs e)
    {
        if (clickPoints.Count == 0) { clickTimer.Stop(); return; }
        var p = clickPoints[clickIndex];
        SetCursorPos(p.X, p.Y); mouse_event(0x0002, 0, 0, 0, UIntPtr.Zero); mouse_event(0x0004, 0, 0, 0, UIntPtr.Zero);
        clickIndex = (clickIndex + 1) % clickPoints.Count; clickTimer.Interval = Math.Clamp(clickPoints[clickIndex].DelayMs, 50, 60000);
    }

    private void NavigateAddress()
    {
        var browser = CurrentBrowser();
        if (browser?.CoreWebView2 is null) return;
        var target = NormalizeUrl(address.Text);
        browser.CoreWebView2.Navigate(target);
    }

    private static string NormalizeUrl(string value)
    {
        value = value.Trim();
        if (string.IsNullOrWhiteSpace(value)) return "https://www.instagram.com/accounts/login/";
        if (!value.Contains("://") && !value.Contains(' ') && value.Contains('.')) return "https://" + value;
        if (!value.Contains("://")) return "https://www.google.com/search?q=" + Uri.EscapeDataString(value);
        return value;
    }

    private void UpdateAddress()
    {
        var source = CurrentBrowser()?.Source;
        if (source is not null) address.Text = source.ToString();
    }

    protected override void OnFormClosed(FormClosedEventArgs e)
    {
        clickTimer.Stop(); clickForm?.Close();
        foreach (TabPage page in tabs.TabPages)
            foreach (var browser in page.Controls.OfType<WebView2>())
                browser.Dispose();
        base.OnFormClosed(e);
    }
}
