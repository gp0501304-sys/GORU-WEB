using System.Drawing;
using System.Runtime.InteropServices;
using System.Text.Json;

namespace GoruWeb.Windows;

internal sealed class AutoClickPoint
{
    public int X { get; set; }
    public int Y { get; set; }
    public int DelayMs { get; set; } = 500;
}

internal sealed class AutoClickerForm : Form
{
    private readonly string saveFile;
    private readonly List<AutoClickPoint> points = new();
    private readonly ListBox pointList = new();
    private readonly NumericUpDown delayInput = new();
    private readonly CheckBox repeat = new();
    private readonly Label stateLabel = new();
    private readonly Button startButton = new();
    private CancellationTokenSource? runToken;
    private readonly NotifyIcon trayIcon = new();

    private static readonly Color Back = Color.FromArgb(14, 19, 30);
    private static readonly Color Surface = Color.FromArgb(25, 34, 50);
    private static readonly Color Surface2 = Color.FromArgb(34, 46, 66);
    private static readonly Color Gold = Color.FromArgb(238, 194, 105);
    private static readonly Color White = Color.FromArgb(239, 243, 250);

    public AutoClickerForm(string dataRoot)
    {
        saveFile = Path.Combine(dataRoot, "autoclicker-points.json");
        LoadPoints();
        Text = "GORU WEB • AUTOCLICKER";
        Size = new Size(430, 570);
        MinimumSize = new Size(390, 500);
        StartPosition = FormStartPosition.CenterScreen;
        BackColor = Back;
        ForeColor = White;
        Font = new Font("Segoe UI", 9F);
        TopMost = true;
        BuildUi();
        RefreshPoints();
        FormClosing += (_, _) => { StopClicking(); trayIcon.Visible = false; trayIcon.Dispose(); };
        KeyDown += (_, e) => { if (e.KeyCode == Keys.Escape) StopClicking(); };
    }

    private void BuildUi()
    {
        var header = new Panel { Dock = DockStyle.Top, Height = 66, BackColor = Surface, Padding = new Padding(16, 10, 12, 8) };
        var title = new Label { Text = "✦  AUTOCLICKER", ForeColor = Gold, Font = new Font("Segoe UI Semibold", 16F), AutoSize = true, Location = new Point(14, 10) };
        var subtitle = new Label { Text = "MULTI-POINT • GLOBAL SCREEN CLICKS", ForeColor = Color.FromArgb(165, 178, 199), Font = new Font("Segoe UI", 8F), AutoSize = true, Location = new Point(17, 39) };
        header.Controls.Add(title);
        header.Controls.Add(subtitle);

        var info = new Label { Text = "Add a point: move your pointer to the target, then press ADD POINT. The controller captures its screen coordinates after a short countdown.", Dock = DockStyle.Top, Height = 58, Padding = new Padding(14, 9, 14, 4), ForeColor = Color.FromArgb(190, 201, 217) };

        pointList.Dock = DockStyle.Fill;
        pointList.BackColor = Color.FromArgb(18, 25, 38);
        pointList.ForeColor = White;
        pointList.BorderStyle = BorderStyle.FixedSingle;
        pointList.Font = new Font("Consolas", 10F);
        pointList.IntegralHeight = false;

        var settings = new Panel { Dock = DockStyle.Bottom, Height = 88, BackColor = Surface, Padding = new Padding(12, 8, 12, 6) };
        var delayLabel = new Label { Text = "DELAY AFTER SELECTED POINT (MS)", ForeColor = Gold, AutoSize = true, Location = new Point(12, 8) };
        delayInput.Minimum = 100;
        delayInput.Maximum = 60000;
        delayInput.Increment = 100;
        delayInput.Value = 500;
        delayInput.Width = 130;
        delayInput.Location = new Point(14, 34);
        delayInput.BackColor = Surface2;
        delayInput.ForeColor = White;
        delayInput.ValueChanged += (_, _) => UpdateSelectedDelay();
        repeat.Text = "Repeat sequence";
        repeat.Checked = true;
        repeat.AutoSize = true;
        repeat.ForeColor = Gold;
        repeat.Location = new Point(165, 38);
        settings.Controls.Add(delayLabel);
        settings.Controls.Add(delayInput);
        settings.Controls.Add(repeat);

        var actions = new FlowLayoutPanel { Dock = DockStyle.Bottom, Height = 122, BackColor = Back, Padding = new Padding(8, 8, 8, 4), WrapContents = true };
        AddAction(actions, "＋ ADD POINT", async (_, _) => await CapturePointAsync(), 112);
        AddAction(actions, "REMOVE", (_, _) => RemovePoint(), 82);
        AddAction(actions, "↑", (_, _) => MovePoint(-1), 45);
        AddAction(actions, "↓", (_, _) => MovePoint(1), 45);
        startButton.Text = "▶ START";
        StyleButton(startButton, true);
        startButton.Width = 112;
        startButton.Height = 36;
        startButton.Click += async (_, _) => await StartClickingAsync();
        actions.Controls.Add(startButton);
        AddAction(actions, "■ STOP", (_, _) => StopClicking(), 88);
        AddAction(actions, "SAVE", (_, _) => SavePoints(), 70);
        AddAction(actions, "HIDE", (_, _) => Hide(), 70);

        stateLabel.Dock = DockStyle.Bottom;
        stateLabel.Height = 26;
        stateLabel.Text = "READY  •  0 POINTS";
        stateLabel.ForeColor = Gold;
        stateLabel.BackColor = Surface;
        stateLabel.TextAlign = ContentAlignment.MiddleLeft;
        stateLabel.Padding = new Padding(12, 0, 0, 0);

        Controls.Add(pointList);
        Controls.Add(actions);
        Controls.Add(settings);
        Controls.Add(stateLabel);
        Controls.Add(info);
        Controls.Add(header);
        pointList.SelectedIndexChanged += (_, _) =>
        {
            if (pointList.SelectedIndex >= 0)
                delayInput.Value = Math.Clamp(points[pointList.SelectedIndex].DelayMs, (int)delayInput.Minimum, (int)delayInput.Maximum);
        };
    }

    private static void StyleButton(Button button, bool primary = false)
    {
        button.FlatStyle = FlatStyle.Flat;
        button.FlatAppearance.BorderColor = Color.FromArgb(104, 87, 53);
        button.BackColor = primary ? Color.FromArgb(112, 82, 35) : Surface2;
        button.ForeColor = primary ? Color.FromArgb(255, 232, 180) : Gold;
        button.Font = new Font("Segoe UI Semibold", 8.5F);
        button.Margin = new Padding(4);
        button.Cursor = Cursors.Hand;
    }

    private static void AddAction(Control parent, string text, EventHandler click, int width)
    {
        var button = new Button { Text = text, Width = width, Height = 36 };
        StyleButton(button);
        button.Click += click;
        parent.Controls.Add(button);
    }

    private async Task CapturePointAsync()
    {
        stateLabel.Text = "MOVE POINTER TO TARGET • CAPTURING IN 3 SECONDS…";
        for (var i = 3; i > 0; i--)
        {
            stateLabel.Text = $"MOVE POINTER TO TARGET • {i}…";
            await Task.Delay(1000);
        }
        if (IsDisposed) return;
        if (GetCursorPos(out var p))
        {
            points.Add(new AutoClickPoint { X = p.X, Y = p.Y, DelayMs = (int)delayInput.Value });
            RefreshPoints();
            pointList.SelectedIndex = points.Count - 1;
            SavePoints();
            stateLabel.Text = $"POINT {points.Count} ADDED  •  X:{p.X}  Y:{p.Y}";
        }
        else stateLabel.Text = "COULD NOT READ POINTER POSITION";
    }

    private void RefreshPoints()
    {
        pointList.Items.Clear();
        for (var i = 0; i < points.Count; i++)
            pointList.Items.Add($"{i + 1:00}   X: {points[i].X,5}   Y: {points[i].Y,5}   DELAY: {points[i].DelayMs,5} ms");
        stateLabel.Text = $"READY  •  {points.Count} POINTS";
    }

    private void UpdateSelectedDelay()
    {
        if (pointList.SelectedIndex < 0 || pointList.SelectedIndex >= points.Count) return;
        points[pointList.SelectedIndex].DelayMs = (int)delayInput.Value;
        var index = pointList.SelectedIndex;
        RefreshPoints();
        pointList.SelectedIndex = index;
        SavePoints();
    }

    private void RemovePoint()
    {
        if (pointList.SelectedIndex < 0) return;
        points.RemoveAt(pointList.SelectedIndex);
        RefreshPoints();
        SavePoints();
    }

    private void MovePoint(int direction)
    {
        var index = pointList.SelectedIndex;
        var next = index + direction;
        if (index < 0 || next < 0 || next >= points.Count) return;
        (points[index], points[next]) = (points[next], points[index]);
        RefreshPoints();
        pointList.SelectedIndex = next;
        SavePoints();
    }

    private async Task StartClickingAsync()
    {
        if (runToken != null || points.Count == 0) return;
        runToken = new CancellationTokenSource();
        var token = runToken.Token;
        startButton.Enabled = false;
        stateLabel.Text = "RUNNING  •  MOVE CURSOR TO STOP BUTTON OR PRESS ESC";
        try
        {
            do
            {
                foreach (var point in points.ToArray())
                {
                    token.ThrowIfCancellationRequested();
                    SetCursorPos(point.X, point.Y);
                    await Task.Delay(35, token);
                    SendLeftClick();
                    await Task.Delay(Math.Clamp(point.DelayMs, 100, 60000), token);
                }
            } while (repeat.Checked && !token.IsCancellationRequested);
        }
        catch (OperationCanceledException) { }
        finally
        {
            runToken?.Dispose();
            runToken = null;
            if (!IsDisposed)
            {
                startButton.Enabled = true;
                stateLabel.Text = "STOPPED";
            }
        }
    }

    private void StopClicking()
    {
        runToken?.Cancel();
        if (IsHandleCreated && !IsDisposed) stateLabel.Text = "STOPPING…";
    }

    private void SavePoints()
    {
        try
        {
            Directory.CreateDirectory(Path.GetDirectoryName(saveFile)!);
            File.WriteAllText(saveFile, JsonSerializer.Serialize(points, new JsonSerializerOptions { WriteIndented = true }));
        }
        catch (Exception ex) { stateLabel.Text = "SAVE ERROR: " + ex.Message; }
    }

    private void LoadPoints()
    {
        try
        {
            if (File.Exists(saveFile))
                points.AddRange(JsonSerializer.Deserialize<List<AutoClickPoint>>(File.ReadAllText(saveFile)) ?? new());
        }
        catch { points.Clear(); }
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct POINT { public int X; public int Y; }

    [StructLayout(LayoutKind.Sequential)]
    private struct INPUT { public uint type; public MOUSEINPUT mi; }

    [StructLayout(LayoutKind.Sequential)]
    private struct MOUSEINPUT
    {
        public int dx, dy;
        public uint mouseData, dwFlags, time;
        public IntPtr dwExtraInfo;
    }

    [DllImport("user32.dll")] private static extern bool GetCursorPos(out POINT point);
    [DllImport("user32.dll")] private static extern bool SetCursorPos(int x, int y);
    [DllImport("user32.dll")] private static extern uint SendInput(uint count, INPUT[] inputs, int size);

    private static void SendLeftClick()
    {
        var inputs = new[]
        {
            new INPUT { type = 0, mi = new MOUSEINPUT { dwFlags = 0x0002 } },
            new INPUT { type = 0, mi = new MOUSEINPUT { dwFlags = 0x0004 } }
        };
        SendInput((uint)inputs.Length, inputs, Marshal.SizeOf<INPUT>());
    }
}
