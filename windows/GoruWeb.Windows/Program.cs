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
        Shown += async (_, _) => await AddTabAsync("https://www.google.com");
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
        var page = new TabPage("New tab") { BackColor = Color.White, Tag = slot };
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
                var title = view.CoreWebView2.DocumentTitle;
                page.Text = string.IsNullOrWhiteSpace(title) ? "New tab" : title;
                if (page.Text.Length > 24) page.Text = page.Text[..24] + "…";
            };
            view.CoreWebView2.SourceChanged += (_, _) =>
            {
                if (tabs.SelectedTab == page) UpdateAddress();
            };
            view.NavigationStarting += (_, _) => status.Text = "Loading…";
            view.NavigationCompleted += (_, e) => status.Text = e.IsSuccess ? "Done" : $"Navigation: {e.WebErrorStatus}";
            view.CoreWebView2.Navigate(NormalizeUrl(initialUrl ?? "https://www.google.com"));
            address.Text = initialUrl ?? "https://www.google.com";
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


    private void ShowScriptManager() { MessageBox.Show("Script manager loading"); }
    private void ShowAutoClicker() { MessageBox.Show("AUTO+ loading"); }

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
        if (string.IsNullOrWhiteSpace(value)) return "https://www.google.com";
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
        foreach (TabPage page in tabs.TabPages)
            foreach (var browser in page.Controls.OfType<WebView2>())
                browser.Dispose();
        base.OnFormClosed(e);
    }
}
