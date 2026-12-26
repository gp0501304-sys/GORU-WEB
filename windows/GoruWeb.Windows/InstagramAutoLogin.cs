using Microsoft.Web.WebView2.Core;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;

namespace GoruWeb.Windows;

internal sealed class InstagramSavedAccount
{
    public string Id { get; set; } = Guid.NewGuid().ToString("N");
    public string Username { get; set; } = "";
    public string ProtectedPassword { get; set; } = "";
}

internal sealed class InstagramAccountManagerForm : Form
{
    private readonly TabState state;
    private readonly Action saveState;
    private readonly ListBox accounts = new();
    private readonly TextBox username = new();
    private readonly TextBox password = new();
    private readonly CheckBox autoLogin = new() { Text = "Auto-fill and click Log In", AutoSize = true };
    private readonly CheckBox autoSms = new() { Text = "If verification appears, choose Text message and Continue", AutoSize = true };

    public InstagramAccountManagerForm(TabState tabState, Action onSave)
    {
        state = tabState;
        saveState = onSave;
        Text = "INSTAGRAM ACCOUNTS — THIS TAB";
        Size = new Size(760, 520);
        MinimumSize = new Size(620, 420);
        StartPosition = FormStartPosition.CenterParent;
        BackColor = Color.FromArgb(15, 19, 29);
        ForeColor = Color.FromArgb(235, 239, 247);
        Font = new Font("Segoe UI", 9F);

        accounts.Dock = DockStyle.Left;
        accounts.Width = 220;
        accounts.BackColor = Color.FromArgb(25, 32, 46);
        accounts.ForeColor = Color.White;
        accounts.SelectedIndexChanged += (_, _) => LoadSelected();
        Controls.Add(accounts);

        var panel = new Panel { Dock = DockStyle.Fill, Padding = new Padding(18), BackColor = Color.FromArgb(20, 26, 38) };
        Controls.Add(panel);
        var heading = new Label { Text = "SAVED INSTAGRAM ACCOUNTS", Dock = DockStyle.Top, Height = 38, ForeColor = Color.FromArgb(226, 183, 91), Font = new Font("Segoe UI Semibold", 12F) };
        panel.Controls.Add(heading);

        var fields = new TableLayoutPanel { Dock = DockStyle.Top, Height = 150, ColumnCount = 1, RowCount = 4, Padding = new Padding(0, 10, 0, 0) };
        fields.RowStyles.Add(new RowStyle(SizeType.Absolute, 26));
        fields.RowStyles.Add(new RowStyle(SizeType.Absolute, 34));
        fields.RowStyles.Add(new RowStyle(SizeType.Absolute, 26));
        fields.RowStyles.Add(new RowStyle(SizeType.Absolute, 34));
        username.Dock = DockStyle.Fill;
        password.Dock = DockStyle.Fill;
        password.UseSystemPasswordChar = true;
        StyleInput(username); StyleInput(password);
        fields.Controls.Add(new Label { Text = "Instagram username", ForeColor = Color.Gainsboro, Dock = DockStyle.Fill }, 0, 0);
        fields.Controls.Add(username, 0, 1);
        fields.Controls.Add(new Label { Text = "Password (encrypted on this Windows account)", ForeColor = Color.Gainsboro, Dock = DockStyle.Fill }, 0, 2);
        fields.Controls.Add(password, 0, 3);
        panel.Controls.Add(fields);

        autoLogin.Dock = DockStyle.Top;
        autoLogin.ForeColor = Color.FromArgb(226, 183, 91);
        autoSms.Dock = DockStyle.Top;
        autoSms.ForeColor = Color.FromArgb(226, 183, 91);
        panel.Controls.Add(autoSms);
        panel.Controls.Add(autoLogin);

        var actions = new FlowLayoutPanel { Dock = DockStyle.Bottom, Height = 48, FlowDirection = FlowDirection.LeftToRight };
        AddAction(actions, "NEW ACCOUNT", () => { accounts.ClearSelected(); username.Clear(); password.Clear(); state.SelectedInstagramAccountId = ""; });
        AddAction(actions, "ADD / UPDATE", SaveAccount);
        AddAction(actions, "DELETE", DeleteAccount);
        AddAction(actions, "SAVE SETTINGS", () => { SaveSelected(); state.AutoLoginEnabled = autoLogin.Checked; state.AutoVerificationSmsEnabled = autoSms.Checked; saveState(); });
        panel.Controls.Add(actions);

        autoLogin.Checked = state.AutoLoginEnabled;
        autoSms.Checked = state.AutoVerificationSmsEnabled;
        RefreshAccounts();
    }

    private static void StyleInput(TextBox box)
    {
        box.BackColor = Color.FromArgb(12, 16, 25);
        box.ForeColor = Color.White;
        box.BorderStyle = BorderStyle.FixedSingle;
    }

    private static void AddAction(Control parent, string text, Action action)
    {
        var button = new Button { Text = text, AutoSize = true, Height = 34, BackColor = Color.FromArgb(39, 49, 68), ForeColor = Color.FromArgb(226, 183, 91), FlatStyle = FlatStyle.Flat, Margin = new Padding(4) };
        button.Click += (_, _) => action();
        parent.Controls.Add(button);
    }

    private void RefreshAccounts()
    {
        accounts.Items.Clear();
        foreach (var item in state.InstagramAccounts) accounts.Items.Add(item.Username);
        var selected = state.InstagramAccounts.FindIndex(a => a.Id == state.SelectedInstagramAccountId);
        if (selected >= 0) accounts.SelectedIndex = selected;
        else if (accounts.Items.Count > 0) accounts.SelectedIndex = 0;
    }

    private void LoadSelected()
    {
        if (accounts.SelectedIndex < 0 || accounts.SelectedIndex >= state.InstagramAccounts.Count) return;
        var item = state.InstagramAccounts[accounts.SelectedIndex];
        state.SelectedInstagramAccountId = item.Id;
        username.Text = item.Username;
        try { password.Text = InstagramAutoLogin.Unprotect(item.ProtectedPassword); }
        catch { password.Clear(); }
    }

    private void SaveSelected()
    {
        if (accounts.SelectedIndex < 0 || accounts.SelectedIndex >= state.InstagramAccounts.Count) return;
        var item = state.InstagramAccounts[accounts.SelectedIndex];
        if (!string.IsNullOrWhiteSpace(username.Text)) item.Username = username.Text.Trim();
        if (!string.IsNullOrEmpty(password.Text)) item.ProtectedPassword = InstagramAutoLogin.Protect(password.Text);
        saveState();
    }

    private void SaveAccount()
    {
        if (string.IsNullOrWhiteSpace(username.Text) || string.IsNullOrEmpty(password.Text))
        {
            MessageBox.Show("Enter both username and password.", "Instagram account", MessageBoxButtons.OK, MessageBoxIcon.Information);
            return;
        }
        InstagramSavedAccount item;
        if (accounts.SelectedIndex >= 0 && accounts.SelectedIndex < state.InstagramAccounts.Count && string.Equals(state.InstagramAccounts[accounts.SelectedIndex].Username, username.Text.Trim(), StringComparison.OrdinalIgnoreCase))
            item = state.InstagramAccounts[accounts.SelectedIndex];
        else
        {
            item = new InstagramSavedAccount();
            state.InstagramAccounts.Add(item);
        }
        item.Username = username.Text.Trim();
        item.ProtectedPassword = InstagramAutoLogin.Protect(password.Text);
        state.SelectedInstagramAccountId = item.Id;
        state.AutoLoginEnabled = autoLogin.Checked;
        state.AutoVerificationSmsEnabled = autoSms.Checked;
        saveState();
        RefreshAccounts();
        accounts.SelectedIndex = state.InstagramAccounts.FindIndex(a => a.Id == item.Id);
        password.Clear();
        MessageBox.Show("Account saved with Windows DPAPI encryption.", "GORU WEB", MessageBoxButtons.OK, MessageBoxIcon.Information);
    }

    private void DeleteAccount()
    {
        if (accounts.SelectedIndex < 0 || accounts.SelectedIndex >= state.InstagramAccounts.Count) return;
        var item = state.InstagramAccounts[accounts.SelectedIndex];
        state.InstagramAccounts.Remove(item);
        if (state.SelectedInstagramAccountId == item.Id) state.SelectedInstagramAccountId = "";
        username.Clear(); password.Clear();
        saveState();
        RefreshAccounts();
    }
}

internal static class InstagramAutoLogin
{
    public static string Protect(string value) =>
        Convert.ToBase64String(ProtectedData.Protect(Encoding.UTF8.GetBytes(value), null, DataProtectionScope.CurrentUser));

    public static string Unprotect(string value) =>
        Encoding.UTF8.GetString(ProtectedData.Unprotect(Convert.FromBase64String(value), null, DataProtectionScope.CurrentUser));

    public static async Task ApplyAsync(CoreWebView2 core, TabState state)
    {
        if (!state.AutoLoginEnabled) return;
        var account = state.InstagramAccounts.FirstOrDefault(a => a.Id == state.SelectedInstagramAccountId);
        if (account == null || string.IsNullOrWhiteSpace(account.Username) || string.IsNullOrWhiteSpace(account.ProtectedPassword)) return;
        string password;
        try { password = Unprotect(account.ProtectedPassword); }
        catch { return; }

        var payload = JsonSerializer.Serialize(new { username = account.Username, password, autoSms = state.AutoVerificationSmsEnabled });
        var script = """
        (() => {
          const cfg = __GORU_CFG__;
          if (window.__goruInstagramAutomationStarted) return;
          window.__goruInstagramAutomationStarted = true;
          let loginSubmitted = false, tryClicked = false, moreClicked = false, textSelectedAt = 0, continueClicked = false;
          const visible = el => !!el && !!(el.offsetWidth || el.offsetHeight || el.getClientRects().length);
          const label = el => ((el.innerText || el.textContent || el.getAttribute('aria-label') || '').trim()).toLowerCase();
          const clickText = (texts, roots = 'button,[role="button"],a,[role="radio"],label,div,span') => {
            for (const el of document.querySelectorAll(roots)) {
              if (!visible(el)) continue;
              const t = label(el);
              if (texts.some(x => t === x || t.includes(x))) { el.click(); return true; }
            }
            return false;
          };
          const setValue = (el, value) => {
            const setter = Object.getOwnPropertyDescriptor(Object.getPrototypeOf(el), 'value')?.set;
            if (setter) setter.call(el, value); else el.value = value;
            el.dispatchEvent(new Event('input', {bubbles:true}));
            el.dispatchEvent(new Event('change', {bubbles:true}));
          };
          const tick = () => {
            const user = document.querySelector('input[name="username"],input[autocomplete="username"],input[type="text"]');
            const pass = document.querySelector('input[name="password"],input[autocomplete="current-password"],input[type="password"]');
            if (!loginSubmitted && user && pass && visible(user) && visible(pass)) {
              setValue(user, cfg.username); setValue(pass, cfg.password);
              const submit = document.querySelector('button[type="submit"]');
              if (submit && visible(submit)) { loginSubmitted = true; submit.click(); return; }
            }
            if (!cfg.autoSms || continueClicked) return;
            if (!tryClicked && clickText(['try another way'])) { tryClicked = true; return; }
            if (tryClicked && !moreClicked && clickText(['show more'])) { moreClicked = true; return; }
            if (moreClicked && !textSelectedAt) {
              if (clickText(['text message','sms'])) { textSelectedAt = Date.now(); return; }
            }
            if (textSelectedAt && !continueClicked && Date.now() - textSelectedAt > 900) {
              if (clickText(['continue'], 'button,[role="button"]')) continueClicked = true;
            }
          };
          const timer = setInterval(() => { try { tick(); } catch (_) {} }, 1200);
          setTimeout(() => clearInterval(timer), 150000);
        })();
        """.Replace("__GORU_CFG__", payload);
        await core.ExecuteScriptAsync(script);
    }
}
