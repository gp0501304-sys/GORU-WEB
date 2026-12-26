using Microsoft.Web.WebView2.Core;
using Microsoft.Web.WebView2.WinForms;
using System.Drawing;
using System.Text.Json;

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

internal sealed class TabState
{
    public string Id { get; set; } = Guid.NewGuid().ToString("N");
    public string Url { get; set; } = "https://www.instagram.com/accounts/login/";
    public string Title { get; set; } = "Instagram";
    public List<BrowserScript> Scripts { get; set; } = new();
    public string CustomCss { get; set; } = "";
    public List<InstagramSavedAccount> InstagramAccounts { get; set; } = new();
    public string SelectedInstagramAccountId { get; set; } = "";
    public bool AutoLoginEnabled { get; set; }
    public bool AutoVerificationSmsEnabled { get; set; }
}

internal sealed class BrowserScript
{
    public string Name { get; set; } = "New script";
    public string Code { get; set; } = "";
    public bool Enabled { get; set; } = true;
    public bool AutoRun { get; set; }
}

internal sealed class AppState
{
    public List<TabState> Tabs { get; set; } = new();
    public int SelectedTab { get; set; }
    public string Notes { get; set; } = "";
    public string ExcelData { get; set; } = "";
    public string Contacts { get; set; } = "";
    public List<string> Bookmarks { get; set; } = new();
}

internal sealed class BrowserForm : Form
{
    private const string InstagramLogin = "https://www.instagram.com/accounts/login/";
    private readonly string dataRoot = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "GORU WEB");
    private readonly string profileRoot;
    private readonly string stateFile;
    private readonly TabControl tabs = new() { Dock = DockStyle.Fill, HotTrack = true };
    private readonly Label status = new() { Dock = DockStyle.Bottom, Height = 24, Text = "Ready", TextAlign = ContentAlignment.MiddleLeft };
    private readonly AppState appState;
    private bool closing;

    private static readonly Color WindowColor = Color.FromArgb(15, 19, 29);
    private static readonly Color PanelColor = Color.FromArgb(25, 32, 46);
    private static readonly Color ButtonColor = Color.FromArgb(39, 49, 68);
    private static readonly Color Gold = Color.FromArgb(226, 183, 91);
    private static readonly Color TextColor = Color.FromArgb(235, 239, 247);

    public BrowserForm()
    {
        profileRoot = Path.Combine(dataRoot, "Profiles");
        stateFile = Path.Combine(dataRoot, "session.json");
        Directory.CreateDirectory(profileRoot);
        appState = LoadState();

        Text = "GORU WEB";
        MinimumSize = new Size(900, 600);
        Size = new Size(1380, 900);
        StartPosition = FormStartPosition.CenterScreen;
        BackColor = WindowColor;
        ForeColor = TextColor;
        Font = new Font("Segoe UI", 9F);
        BuildInterface();

        Shown += async (_, _) =>
        {
            var saved = appState.Tabs.Count > 0 ? appState.Tabs.ToList() : new List<TabState> { new() };
            foreach (var tab in saved) await AddTabAsync(tab, false);
            if (tabs.TabPages.Count == 0) await AddTabAsync(new TabState(), false);
            tabs.SelectedIndex = Math.Clamp(appState.SelectedTab, 0, tabs.TabPages.Count - 1);
            SaveState();
        };
        FormClosing += (_, _) => { closing = true; SaveState(); };
    }

    private AppState LoadState()
    {
        try
        {
            if (File.Exists(stateFile))
                return JsonSerializer.Deserialize<AppState>(File.ReadAllText(stateFile)) ?? new AppState();
        }
        catch { }
        return new AppState();
    }

    private void SaveState()
    {
        if (closing || !Directory.Exists(dataRoot)) { }
        try
        {
            appState.Tabs = tabs.TabPages.Cast<TabPage>()
                .Select(p => p.Tag as TabState)
                .Where(s => s != null).Cast<TabState>().ToList();
            appState.SelectedTab = Math.Max(0, tabs.SelectedIndex);
            Directory.CreateDirectory(dataRoot);
            var temp = stateFile + ".tmp";
            File.WriteAllText(temp, JsonSerializer.Serialize(appState, new JsonSerializerOptions { WriteIndented = true }));
            File.Copy(temp, stateFile, true);
            File.Delete(temp);
        }
        catch (Exception ex) { status.Text = "Auto-save warning: " + ex.Message; }
    }

    private void BuildInterface()
    {
        var header = new Panel { Dock = DockStyle.Top, Height = 54, BackColor = PanelColor, Padding = new Padding(12, 8, 12, 6) };
        var brand = new Label { Text = "◆  GORU WEB", AutoSize = true, ForeColor = Gold, Font = new Font("Segoe UI Semibold", 15F), Location = new Point(12, 13) };
        header.Controls.Add(brand);

        var toolbar = new FlowLayoutPanel { Dock = DockStyle.Top, Height = 48, WrapContents = false, BackColor = WindowColor, Padding = new Padding(8, 7, 8, 4) };
        AddButton(toolbar, "←", (_, _) => CurrentBrowser()?.GoBack());
        AddButton(toolbar, "→", (_, _) => CurrentBrowser()?.GoForward());
        AddButton(toolbar, "↻", (_, _) => CurrentBrowser()?.Reload());
        AddButton(toolbar, "⌂", (_, _) => NavigateCurrent(InstagramLogin));
        AddButton(toolbar, "‹ PREV TAB", (_, _) => SelectRelativeTab(-1));
        AddButton(toolbar, "NEXT TAB ›", (_, _) => SelectRelativeTab(1));
        AddButton(toolbar, "+ NEW TAB", async (_, _) => await AddTabAsync(new TabState()));
        AddButton(toolbar, "SCRIPTS", (_, _) => OpenScriptManager());
        AddButton(toolbar, "CSS", (_, _) => OpenCssManager());
        AddButton(toolbar, "TOOLS", (_, _) => OpenToolsMenu());
        AddButton(toolbar, "✦ AUTOCLICKER", (_, _) => OpenAutoClicker());
        AddButton(toolbar, "IG ACCOUNTS", (_, _) => OpenInstagramAccounts());
        AddButton(toolbar, "PRIVACY", (_, _) => OpenPrivacyMenu());
        AddButton(toolbar, "BOOKMARK", (_, _) => AddBookmark());
        AddButton(toolbar, "⋮", (_, _) => OpenMainMenu());

        tabs.DrawMode = TabDrawMode.OwnerDrawFixed;
        tabs.ItemSize = new Size(170, 34);
        tabs.SizeMode = TabSizeMode.Fixed;
        tabs.DrawItem += (_, e) =>
        {
            var selected = e.Index == tabs.SelectedIndex;
            using var brush = new SolidBrush(selected ? Color.FromArgb(53, 45, 31) : PanelColor);
            using var border = new Pen(selected ? Gold : Color.FromArgb(49, 62, 82), selected ? 2 : 1);
            var r = Rectangle.Inflate(e.Bounds, -3, -3);
            e.Graphics.SmoothingMode = System.Drawing.Drawing2D.SmoothingMode.AntiAlias;
            using var path = new System.Drawing.Drawing2D.GraphicsPath();
            const int d = 16;
            path.AddArc(r.X, r.Y, d, d, 180, 90);
            path.AddArc(r.Right - d, r.Y, d, d, 270, 90);
            path.AddArc(r.Right - d, r.Bottom - d, d, d, 0, 90);
            path.AddArc(r.X, r.Bottom - d, d, d, 90, 90);
            path.CloseFigure();
            e.Graphics.FillPath(brush, path);
            e.Graphics.DrawPath(border, path);

            var labelRect = new Rectangle(r.X + 7, r.Y, r.Width - 34, r.Height);
            TextRenderer.DrawText(e.Graphics, $"TAB {e.Index + 1}", new Font("Segoe UI Semibold", 9F), labelRect, selected ? Gold : TextColor, TextFormatFlags.Left | TextFormatFlags.VerticalCenter);
            var closeRect = new Rectangle(r.Right - 25, r.Y + 5, 19, 19);
            using var closeBrush = new SolidBrush(selected ? Color.FromArgb(100, 82, 48) : Color.FromArgb(43, 53, 70));
            e.Graphics.FillEllipse(closeBrush, closeRect);
            TextRenderer.DrawText(e.Graphics, "×", new Font("Segoe UI Semibold", 11F), closeRect, selected ? Color.White : Gold, TextFormatFlags.HorizontalCenter | TextFormatFlags.VerticalCenter);
        };
        tabs.MouseDown += async (_, e) =>
        {
            if (e.Button != MouseButtons.Left) return;
            for (var i = 0; i < tabs.TabPages.Count; i++)
            {
                var rect = tabs.GetTabRect(i);
                var closeRect = new Rectangle(rect.Right - 29, rect.Top + 5, 22, 22);
                if (closeRect.Contains(e.Location))
                {
                    await CloseTabAsync(tabs.TabPages[i]);
                    return;
                }
            }
        };
        tabs.BackColor = WindowColor;
        tabs.ForeColor = TextColor;
        tabs.SelectedIndexChanged += (_, _) => { tabs.Invalidate(); SaveState(); };
        status.BackColor = PanelColor;
        status.ForeColor = Gold;

        Controls.Add(tabs);
        Controls.Add(status);
        Controls.Add(toolbar);
        Controls.Add(header);
    }

    private static void AddButton(Control parent, string text, EventHandler click)
    {
        var b = new Button { Text = text, AutoSize = true, Height = 34, FlatStyle = FlatStyle.Flat, BackColor = Color.FromArgb(34, 44, 62), ForeColor = Gold, Font = new Font("Segoe UI Semibold", 8.5F), Margin = new Padding(4, 1, 5, 1), Padding = new Padding(9, 0, 9, 0), Cursor = Cursors.Hand };
        b.FlatAppearance.BorderColor = Color.FromArgb(104, 87, 53);
        b.FlatAppearance.MouseOverBackColor = Color.FromArgb(58, 49, 34);
        b.FlatAppearance.MouseDownBackColor = Color.FromArgb(79, 62, 37);
        b.Click += click;
        parent.Controls.Add(b);
    }

    private WebView2? CurrentBrowser() => tabs.SelectedTab?.Controls.OfType<WebView2>().FirstOrDefault();
    private TabState? CurrentState() => tabs.SelectedTab?.Tag as TabState;
    private void NavigateCurrent(string url) { if (CurrentBrowser()?.CoreWebView2 is { } core) core.Navigate(url); }

    private async Task AddTabAsync(TabState state, bool select = true)
    {
        var page = new TabPage("Loading…") { BackColor = WindowColor, Tag = state };
        var view = new WebView2 { Dock = DockStyle.Fill, DefaultBackgroundColor = Color.White };
        page.Controls.Add(view);
        tabs.TabPages.Add(page);
        UpdateTabLabels();
        if (select) tabs.SelectedTab = page;
        status.Text = "Starting isolated browser profile…";

        try
        {
            var userData = Path.Combine(profileRoot, state.Id);
            Directory.CreateDirectory(userData);
            var environment = await CoreWebView2Environment.CreateAsync(null, userData);
            await view.EnsureCoreWebView2Async(environment);
            view.CoreWebView2.Settings.AreDefaultContextMenusEnabled = true;
            view.CoreWebView2.Settings.IsStatusBarEnabled = false;
            view.CoreWebView2.DocumentTitleChanged += (_, _) =>
            {
                state.Title = view.CoreWebView2.DocumentTitle;
                UpdateTabLabels();
                SaveState();
            };
            view.CoreWebView2.SourceChanged += (_, _) =>
            {
                state.Url = view.Source?.ToString() ?? state.Url;
                SaveState();
            };
            view.NavigationStarting += (_, _) => status.Text = "Loading " + page.Text;
            view.NavigationCompleted += async (_, e) =>
            {
                status.Text = e.IsSuccess ? "Ready  •  " + page.Text : "Page load error: " + e.WebErrorStatus;
                await ApplyPageCustomizationsAsync(view, state);
                await InstagramAutoLogin.ApplyAsync(view.CoreWebView2, state);
                SaveState();
            };
            view.CoreWebView2.Navigate(string.IsNullOrWhiteSpace(state.Url) ? InstagramLogin : state.Url);
            page.ContextMenuStrip = CreateTabMenu(page, view);
        }
        catch (Exception ex)
        {
            status.Text = "WebView2 initialization failed";
            MessageBox.Show("GORU WEB could not start its Chromium engine. Install Microsoft Edge WebView2 Runtime and reopen the app.\n\n" + ex.Message, "GORU WEB", MessageBoxButtons.OK, MessageBoxIcon.Error);
        }
        SaveState();
    }

    private void UpdateTabLabels()
    {
        for (var i = 0; i < tabs.TabPages.Count; i++)
            tabs.TabPages[i].Text = $"TAB {i + 1}";
        tabs.Invalidate();
    }

    private void SelectRelativeTab(int offset)
    {
        if (tabs.TabPages.Count < 2) return;
        var next = (tabs.SelectedIndex + offset + tabs.TabPages.Count) % tabs.TabPages.Count;
        tabs.SelectedIndex = next;
    }

    private async Task CloseTabAsync(TabPage page)
    {
        if (!tabs.TabPages.Contains(page)) return;
        if (tabs.TabPages.Count == 1)
        {
            status.Text = "At least one tab must remain open";
            return;
        }

        var wasSelected = tabs.SelectedTab == page;
        tabs.TabPages.Remove(page);
        page.Dispose();
        UpdateTabLabels();
        if (wasSelected && tabs.TabPages.Count > 0)
            tabs.SelectedIndex = Math.Min(tabs.SelectedIndex, tabs.TabPages.Count - 1);
        SaveState();
        await Task.CompletedTask;
    }

    private ContextMenuStrip CreateTabMenu(TabPage page, WebView2 view)
    {
        var menu = new ContextMenuStrip();
        menu.Items.Add("Reload tab", null, (_, _) => view.Reload());
        menu.Items.Add("Clear this tab data", null, async (_, _) => await ClearTabDataAsync(page, view));
        menu.Items.Add("Close tab", null, async (_, _) => await CloseTabAsync(page));
        return menu;
    }

    private async Task ApplyPageCustomizationsAsync(WebView2 view, TabState state)
    {
        try
        {
            foreach (var script in state.Scripts.Where(s => s.Enabled && s.AutoRun && !string.IsNullOrWhiteSpace(s.Code)))
                await view.CoreWebView2.ExecuteScriptAsync(script.Code);
            if (!string.IsNullOrWhiteSpace(state.CustomCss))
            {
                var css = JsonSerializer.Serialize(state.CustomCss);
                await view.CoreWebView2.ExecuteScriptAsync($"(()=>{{let s=document.getElementById('goru-custom-css');if(!s){{s=document.createElement('style');s.id='goru-custom-css';document.head.appendChild(s)}}s.textContent={css}}})()");
            }
        }
        catch { }
    }

    private void OpenScriptManager()
    {
        var state = CurrentState(); var view = CurrentBrowser();
        if (state == null || view?.CoreWebView2 == null) return;
        using var form = ToolForm("PER-TAB JAVASCRIPT MANAGER", 820, 580);
        var list = new ListBox { Dock = DockStyle.Left, Width = 190, BackColor = PanelColor, ForeColor = TextColor };
        var editor = new TextBox { Multiline = true, ScrollBars = ScrollBars.Both, AcceptsTab = true, Dock = DockStyle.Fill, BackColor = Color.FromArgb(12, 16, 25), ForeColor = TextColor, Font = new Font("Consolas", 10) };
        var enabled = new CheckBox { Text = "Enabled", Checked = true, ForeColor = Gold, AutoSize = true };
        var autorun = new CheckBox { Text = "Auto-run after page load", ForeColor = Gold, AutoSize = true };
        var bottom = new FlowLayoutPanel { Dock = DockStyle.Bottom, Height = 44, BackColor = PanelColor };
        BrowserScript? selected = null;
        void RefreshList() { list.Items.Clear(); foreach (var s in state.Scripts) list.Items.Add(s.Name); }
        void LoadSelected() { if (selected == null) return; editor.Text = selected.Code; enabled.Checked = selected.Enabled; autorun.Checked = selected.AutoRun; }
        list.SelectedIndexChanged += (_, _) => { if (selected != null) { selected.Code = editor.Text; selected.Enabled = enabled.Checked; selected.AutoRun = autorun.Checked; } selected = list.SelectedIndex >= 0 ? state.Scripts[list.SelectedIndex] : null; LoadSelected(); };
        AddButton(bottom, "ADD SCRIPT", (_, _) => { selected = new BrowserScript { Name = "Script " + (state.Scripts.Count + 1) }; state.Scripts.Add(selected); RefreshList(); list.SelectedIndex = state.Scripts.Count - 1; });
        AddButton(bottom, "DELETE", (_, _) => { if (list.SelectedIndex >= 0) { state.Scripts.RemoveAt(list.SelectedIndex); selected = null; RefreshList(); editor.Clear(); SaveState(); } });
        AddButton(bottom, "SAVE", (_, _) => { if (selected != null) { selected.Code = editor.Text; selected.Enabled = enabled.Checked; selected.AutoRun = autorun.Checked; } SaveState(); status.Text = "Scripts saved locally"; });
        AddButton(bottom, "RUN NOW", async (_, _) => { if (selected != null) { selected.Code = editor.Text; await view.CoreWebView2.ExecuteScriptAsync(selected.Code); status.Text = "Script executed"; } });
        var options = new FlowLayoutPanel { Dock = DockStyle.Top, Height = 34, BackColor = PanelColor }; options.Controls.Add(enabled); options.Controls.Add(autorun);
        form.Controls.Add(editor); form.Controls.Add(list); form.Controls.Add(options); form.Controls.Add(bottom);
        RefreshList(); if (state.Scripts.Count > 0) list.SelectedIndex = 0; form.ShowDialog(this);
        if (selected != null) { selected.Code = editor.Text; selected.Enabled = enabled.Checked; selected.AutoRun = autorun.Checked; } SaveState();
    }

    private void OpenCssManager()
    {
        var state = CurrentState(); var view = CurrentBrowser(); if (state == null || view?.CoreWebView2 == null) return;
        using var form = ToolForm("CUSTOM CSS MANAGER", 760, 520);
        var editor = new TextBox { Multiline = true, AcceptsTab = true, ScrollBars = ScrollBars.Both, Dock = DockStyle.Fill, Font = new Font("Consolas", 10), BackColor = Color.FromArgb(12, 16, 25), ForeColor = TextColor, Text = state.CustomCss };
        var bar = new FlowLayoutPanel { Dock = DockStyle.Bottom, Height = 42, BackColor = PanelColor };
        AddButton(bar, "SAVE CSS", async (_, _) => { state.CustomCss = editor.Text; SaveState(); await ApplyPageCustomizationsAsync(view, state); status.Text = "Custom CSS saved"; });
        AddButton(bar, "CLEAR CSS", (_, _) => { editor.Clear(); state.CustomCss = ""; SaveState(); });
        form.Controls.Add(editor); form.Controls.Add(bar); form.ShowDialog(this);
    }

    private void OpenToolsMenu()
    {
        var menu = new ContextMenuStrip();
        menu.Items.Add("Floating Notes", null, (_, _) => OpenPersistentEditor("NOTES", () => appState.Notes, v => appState.Notes = v));
        menu.Items.Add("Floating Excel / CSV", null, (_, _) => OpenPersistentEditor("EXCEL DATA  •  CSV", () => appState.ExcelData, v => appState.ExcelData = v));
        menu.Items.Add("Contacts", null, (_, _) => OpenPersistentEditor("CONTACTS", () => appState.Contacts, v => appState.Contacts = v));
        menu.Items.Add("✦ AutoClicker", null, (_, _) => OpenAutoClicker());
        menu.Items.Add("Click Manager", null, (_, _) => OpenClickManager());
        menu.Show(Cursor.Position);
    }

    private void OpenPersistentEditor(string title, Func<string> get, Action<string> set)
    {
        using var form = ToolForm(title, 760, 520);
        var editor = new TextBox { Multiline = true, AcceptsTab = true, ScrollBars = ScrollBars.Both, Dock = DockStyle.Fill, BackColor = Color.FromArgb(12, 16, 25), ForeColor = TextColor, Font = new Font("Consolas", 10), Text = get() };
        var bar = new FlowLayoutPanel { Dock = DockStyle.Bottom, Height = 42, BackColor = PanelColor };
        AddButton(bar, "SAVE LOCALLY", (_, _) => { set(editor.Text); SaveState(); status.Text = title + " saved"; });
        form.Controls.Add(editor); form.Controls.Add(bar); form.FormClosing += (_, _) => { set(editor.Text); SaveState(); }; form.ShowDialog(this);
    }

    private void OpenClickManager()
    {
        using var form = ToolForm("CLICK MANAGER", 540, 260);
        var selector = new TextBox { Dock = DockStyle.Top, PlaceholderText = "CSS selector (example: button.submit)" };
        var bar = new FlowLayoutPanel { Dock = DockStyle.Bottom, Height = 42, BackColor = PanelColor };
        AddButton(bar, "CLICK ONCE", async (_, _) => { if (CurrentBrowser()?.CoreWebView2 is { } core) await core.ExecuteScriptAsync($"document.querySelector({JsonSerializer.Serialize(selector.Text)})?.click()"); });
        AddButton(bar, "STOP / CLOSE", (_, _) => form.Close());
        form.Controls.Add(new Label { Text = "Enter a CSS selector for the element to click on the current webpage.", Dock = DockStyle.Top, Height = 42, ForeColor = Gold, Padding = new Padding(10) });
        form.Controls.Add(selector); form.Controls.Add(bar); form.ShowDialog(this);
    }

    private void OpenPrivacyMenu()
    {
        var menu = new ContextMenuStrip();
        menu.Items.Add("Clear Current Tab Data", null, async (_, _) => { var p = tabs.SelectedTab; var b = CurrentBrowser(); if (p != null && b != null) await ClearTabDataAsync(p, b); });
        menu.Items.Add("Clear All Tab Data", null, async (_, _) => await ClearAllTabDataAsync());
        menu.Items.Add("Backup GORU WEB Data", null, (_, _) => BackupData());
        menu.Show(Cursor.Position);
    }

    private async Task ClearTabDataAsync(TabPage page, WebView2 browser)
    {
        if (browser.CoreWebView2 == null) return;
        if (MessageBox.Show("Clear cookies, cache, and website storage for this tab profile only?", "Clear tab data", MessageBoxButtons.YesNo, MessageBoxIcon.Warning) != DialogResult.Yes) return;
        await browser.CoreWebView2.Profile.ClearBrowsingDataAsync();
        browser.CoreWebView2.Reload();
        status.Text = "Current tab website data cleared";
    }

    private async Task ClearAllTabDataAsync()
    {
        if (MessageBox.Show("Clear cookies, cache, and website storage for ALL GORU WEB tab profiles? Saved scripts, notes, bookmarks, and settings will remain.", "Clear all tab data", MessageBoxButtons.YesNo, MessageBoxIcon.Warning) != DialogResult.Yes) return;
        foreach (TabPage page in tabs.TabPages)
        {
            var browser = page.Controls.OfType<WebView2>().FirstOrDefault();
            if (browser?.CoreWebView2 != null) await browser.CoreWebView2.Profile.ClearBrowsingDataAsync();
        }
        var activeIds = tabs.TabPages.Cast<TabPage>().Select(p => (p.Tag as TabState)?.Id).Where(x => x != null).ToHashSet();
        foreach (var dir in Directory.GetDirectories(profileRoot))
        {
            if (!activeIds.Contains(Path.GetFileName(dir)))
            {
                try { Directory.Delete(dir, true); } catch { }
            }
        }
        foreach (TabPage page in tabs.TabPages) page.Controls.OfType<WebView2>().FirstOrDefault()?.Reload();
        status.Text = "All tab website data cleared; scripts and app data preserved";
    }

    private void AddBookmark()
    {
        var url = CurrentBrowser()?.Source?.ToString();
        if (string.IsNullOrWhiteSpace(url)) return;
        if (!appState.Bookmarks.Contains(url)) appState.Bookmarks.Add(url);
        SaveState(); status.Text = "Bookmark saved";
    }

    private void OpenMainMenu()
    {
        var menu = new ContextMenuStrip();
        menu.Items.Add("Bookmarks", null, (_, _) => ShowBookmarks());
        menu.Items.Add("Settings / About", null, (_, _) => MessageBox.Show("GORU WEB\nDark desktop browser • Microsoft Edge WebView2\nSession data is saved locally in your Windows profile.", "About GORU WEB"));
        menu.Items.Add("Backup / Restore", null, (_, _) => BackupData());
        menu.Show(Cursor.Position);
    }

    private void ShowBookmarks()
    {
        using var form = ToolForm("BOOKMARKS", 620, 420);
        var list = new ListBox { Dock = DockStyle.Fill, BackColor = PanelColor, ForeColor = TextColor };
        foreach (var b in appState.Bookmarks) list.Items.Add(b);
        var bar = new FlowLayoutPanel { Dock = DockStyle.Bottom, Height = 42, BackColor = PanelColor };
        AddButton(bar, "OPEN", (_, _) => { if (list.SelectedItem is string url) NavigateCurrent(url); form.Close(); });
        AddButton(bar, "REMOVE", (_, _) => { if (list.SelectedIndex >= 0) { appState.Bookmarks.RemoveAt(list.SelectedIndex); list.Items.RemoveAt(list.SelectedIndex); SaveState(); } });
        form.Controls.Add(list); form.Controls.Add(bar); form.ShowDialog(this);
    }

    private void BackupData()
    {
        using var dialog = new SaveFileDialog { Filter = "GORU WEB backup (*.zip)|*.zip", FileName = "GORU-WEB-Backup.zip" };
        if (dialog.ShowDialog(this) != DialogResult.OK) return;
        try
        {
            SaveState();
            if (File.Exists(dialog.FileName)) File.Delete(dialog.FileName);
            System.IO.Compression.ZipFile.CreateFromDirectory(dataRoot, dialog.FileName);
            status.Text = "Backup created";
        }
        catch (Exception ex) { MessageBox.Show(ex.Message, "Backup failed"); }
    }

    private void OpenInstagramAccounts()
    {
        var state = CurrentState();
        if (state == null) return;
        using var form = new InstagramAccountManagerForm(state, SaveState);
        form.ShowDialog(this);
        SaveState();
        CurrentBrowser()?.Reload();
    }

    private void OpenAutoClicker()
    {
        var form = new AutoClickerForm(dataRoot);
        form.Show(this);
    }

    private Form ToolForm(string title, int width, int height)
    {
        var form = new Form { Text = title, Size = new Size(width, height), StartPosition = FormStartPosition.CenterParent, BackColor = WindowColor, ForeColor = TextColor, MinimumSize = new Size(420, 240), Font = new Font("Segoe UI", 9F) };
        return form;
    }
}
