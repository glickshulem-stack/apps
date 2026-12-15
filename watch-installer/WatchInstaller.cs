// Quillsong Watch Installer: a small Windows window that puts the newest Quillsong Watch app on Su's watch.
// Built by .github/workflows/build-watch-installer.yml with the .NET Framework compiler (C# 5, no extra files).
using System;
using System.Diagnostics;
using System.Drawing;
using System.IO;
using System.IO.Compression;
using System.Net;
using System.Text.RegularExpressions;
using System.Threading.Tasks;
using System.Windows.Forms;

[assembly: System.Reflection.AssemblyTitle("Quillsong Watch Installer")]
[assembly: System.Reflection.AssemblyVersion("0.2.0.0")]

class WatchInstaller : Form
{
    const string VERSION = "0.2";
    const string PKG = "com.glickshulem.quillwatch";
    const string VAULT_PKG = "com.glickshulem.watchvault";   // Watch Vault: the app store on the watch
    const string RELEASES = "https://api.github.com/repos/glickshulem-stack/apps/releases?per_page=100";

    static readonly Color BG = Color.FromArgb(0x0f, 0x16, 0x26), CARD = Color.FromArgb(0x17, 0x21, 0x36),
        INPUT = Color.FromArgb(0x1f, 0x2b, 0x43), TEXT = Color.FromArgb(0xf1, 0xf3, 0xf8),
        MUTED = Color.FromArgb(0xa8, 0xb2, 0xc7), GOLD = Color.FromArgb(0xe2, 0xbc, 0x6a),
        GOLDBTN = Color.FromArgb(0xe0, 0xb8, 0x62), DARK = Color.FromArgb(0x2a, 0x1d, 0x10),
        OK = Color.FromArgb(0xe2, 0xbc, 0x6a), BAD = Color.FromArgb(0xe0, 0x70, 0x70);

    readonly string home = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "QuillsongWatch");
    string Adb { get { return Path.Combine(home, "platform-tools", "adb.exe"); } }
    string SavedFile { get { return Path.Combine(home, "watch.txt"); } }

    Label watchLine, versionLine, status;
    Button installBtn, vaultBtn, connectBtn, checkBtn, portBtn;
    Panel portRow; Label ipLabel; TextBox portBox;
    string serial, onWatch, newest, apkUrl, vaultOnWatch, vaultNewest, vaultUrl;
    bool busy;

    [STAThread]
    static void Main()
    {
        ServicePointManager.SecurityProtocol = SecurityProtocolType.Tls12;
        Application.EnableVisualStyles();
        Application.Run(new WatchInstaller());
    }

    WatchInstaller()
    {
        Text = "Quillsong Watch Installer  v" + VERSION;
        BackColor = BG; ForeColor = TEXT;
        Font = new Font("Segoe UI", 10f);
        FormBorderStyle = FormBorderStyle.FixedSingle; MaximizeBox = false;
        ClientSize = new Size(520, 414);
        StartPosition = FormStartPosition.CenterScreen;
        try { Icon = Icon.ExtractAssociatedIcon(Application.ExecutablePath); } catch { }

        var title = new Label { Text = "Quillsong Watch", ForeColor = GOLD, Font = new Font("Segoe UI Semibold", 17f), AutoSize = true, Location = new Point(24, 18) };
        var card = new Panel { BackColor = CARD, Location = new Point(24, 66), Size = new Size(472, 96) };
        card.Controls.Add(new Label { Text = "Your watch", ForeColor = MUTED, AutoSize = true, Location = new Point(14, 10) });
        watchLine = new Label { Text = "Looking for your watch…", ForeColor = TEXT, Font = new Font("Segoe UI", 12f), AutoSize = false, Size = new Size(450, 26), Location = new Point(12, 32) };
        versionLine = new Label { Text = "", ForeColor = MUTED, AutoSize = false, Size = new Size(450, 22), Location = new Point(14, 64) };
        card.Controls.Add(watchLine); card.Controls.Add(versionLine);

        installBtn = MakeButton("Install on watch", GOLDBTN, DARK, new Point(24, 176), new Size(472, 54), 13f);
        installBtn.Click += delegate { Install(); };
        vaultBtn = MakeButton("Install Watch Vault (app store for the watch)", INPUT, GOLD, new Point(24, 240), new Size(472, 46), 11f);
        vaultBtn.Click += delegate { InstallVault(); };
        connectBtn = MakeButton("Connect a new watch…", INPUT, TEXT, new Point(24, 298), new Size(230, 42), 10.5f);
        connectBtn.Click += delegate { Pair(); };
        checkBtn = MakeButton("Check again", INPUT, TEXT, new Point(266, 298), new Size(230, 42), 10.5f);
        checkBtn.Click += delegate { Refresh2(); };
        status = new Label { Text = "Wireless debugging must be ON on the watch.", ForeColor = MUTED, AutoSize = false, Size = new Size(472, 50), Location = new Point(24, 354) };

        // remembered watch, port only: the watch's address stays the same, only the port changes
        portRow = new Panel { BackColor = BG, Location = new Point(24, 350), Size = new Size(472, 34), Visible = false };
        ipLabel = new Label { ForeColor = TEXT, AutoSize = false, Size = new Size(170, 28), Location = new Point(0, 6), TextAlign = ContentAlignment.MiddleRight };
        portBox = new TextBox { Location = new Point(174, 4), Size = new Size(90, 28), BackColor = INPUT, ForeColor = TEXT, BorderStyle = BorderStyle.FixedSingle, MaxLength = 5 };
        portBtn = MakeButton("Connect", GOLDBTN, DARK, new Point(274, 2), new Size(120, 30), 10f);
        portBtn.Click += delegate { ConnectPort(); };
        portBox.KeyDown += delegate (object o, KeyEventArgs e) { if (e.KeyCode == Keys.Enter) { e.SuppressKeyPress = true; ConnectPort(); } };
        portRow.Controls.AddRange(new Control[] { ipLabel, portBox, portBtn });
        Controls.AddRange(new Control[] { title, card, installBtn, vaultBtn, connectBtn, checkBtn, portRow, status });
        Shown += delegate { Refresh2(); };
    }

    Button MakeButton(string text, Color back, Color fore, Point at, Size size, float font)
    {
        var b = new Button { Text = text, BackColor = back, ForeColor = fore, Location = at, Size = size, FlatStyle = FlatStyle.Flat, Font = new Font("Segoe UI Semibold", font), Cursor = Cursors.Hand };
        b.FlatAppearance.BorderSize = 0;
        return b;
    }

    void Say(string text, bool bad = false)
    {
        Ui(delegate { status.Text = text; status.ForeColor = bad ? BAD : MUTED; });
    }

    void Ui(Action a) { if (InvokeRequired) BeginInvoke(a); else a(); }

    void SetBusy(bool on)
    {
        busy = on;
        Ui(delegate { installBtn.Enabled = vaultBtn.Enabled = connectBtn.Enabled = checkBtn.Enabled = !on; UseWaitCursor = on; UpdateButtons(); });
    }

    void UpdateButtons()
    {
        if (serial == null) installBtn.Text = "Install on watch";
        else if (newest == null) installBtn.Text = "Install on watch";
        else if (onWatch == newest) installBtn.Text = "Up to date (v" + newest + ") · install again";
        else installBtn.Text = "Install v" + newest + " on watch";
        if (serial == null || vaultNewest == null) vaultBtn.Text = "Install Watch Vault (app store for the watch)";
        else if (vaultOnWatch == null) vaultBtn.Text = "Install Watch Vault v" + vaultNewest + " (app store for the watch)";
        else if (vaultOnWatch == vaultNewest) vaultBtn.Text = "Watch Vault v" + vaultNewest + " is on the watch · install again";
        else vaultBtn.Text = "Update Watch Vault to v" + vaultNewest;
    }

    // ---------- background work ----------
    void Run(Action work)
    {
        if (busy) return;
        SetBusy(true);
        Task.Run(delegate
        {
            try { work(); }
            catch (Exception e) { Say("Problem: " + e.Message, true); }
            finally { SetBusy(false); }
        });
    }

    void Refresh2()
    {
        Run(delegate
        {
            EnsureAdb();
            Say("Looking for your watch…");
            serial = FindWatch();
            if (serial == null)
            {
                Ui(delegate { watchLine.Text = "● Not connected"; watchLine.ForeColor = BAD; });
                string ip = SavedIp();
                if (ip != null)
                {
                    Ui(delegate { ipLabel.Text = ip + " :"; portRow.Visible = true; status.Top = 390; ClientSize = new Size(520, 446); portBox.Focus(); });
                    Say("Turn ON Wireless debugging on the watch and type only the port it shows (the numbers after the colon).");
                }
                else Say("First time? Press \"Connect a new watch…\".");
            }
            else
            {
                var ipm = Regex.Match(serial, @"^(\d+\.\d+\.\d+\.\d+):\d+$");
                if (ipm.Success) { Directory.CreateDirectory(home); File.WriteAllText(SavedFile, ipm.Groups[1].Value); }
                Ui(delegate { portRow.Visible = false; status.Top = 354; ClientSize = new Size(520, 414); });
                string model = Shell("getprop ro.product.model").Trim();
                Ui(delegate { watchLine.Text = "● " + (model.Length > 0 ? model : "Watch") + ": connected"; watchLine.ForeColor = OK; });
                var m = Regex.Match(Shell("dumpsys package " + PKG), @"versionName=(\S+)");
                onWatch = m.Success ? m.Groups[1].Value : null;
                var vm = Regex.Match(Shell("dumpsys package " + VAULT_PKG), @"versionName=(\S+)");
                vaultOnWatch = vm.Success ? vm.Groups[1].Value : null;
            }
            Say("Checking GitHub for the newest version…");
            FindNewest();
            Ui(delegate
            {
                versionLine.Text = "On the watch: " + (onWatch != null ? "v" + onWatch : serial == null ? "?" : "not installed")
                    + "   ·   Newest: " + (newest != null ? "v" + newest : "?");
                UpdateButtons();
            });
            if (serial != null) Say(onWatch == newest ? "Your watch has the newest version." : "Ready. Press the gold button to install.");
        });
    }

    void Install()
    {
        Run(delegate
        {
            EnsureAdb();
            if (serial == null) serial = FindWatch();
            if (serial == null) throw new Exception("Can't reach the watch. Turn ON Wireless debugging on the watch, then press Check again.");
            if (apkUrl == null) FindNewest();
            if (apkUrl == null) throw new Exception("Couldn't find the app on GitHub. Check the internet and try again.");
            Say("Downloading v" + newest + "…");
            string apk = Path.Combine(home, "quillwatch.apk");
            using (var wc = new WebClient()) { wc.Headers.Add("User-Agent", "QuillsongWatchInstaller"); wc.DownloadFile(apkUrl, apk); }
            Say("Installing on the watch… (if the watch asks, tap Allow)");
            string output = AdbRun("-s " + serial + " install -r \"" + apk + "\"", 180000);
            if (!output.Contains("Success")) throw new Exception("The watch said: " + output.Trim());
            onWatch = newest;
            Ui(delegate { versionLine.Text = "On the watch: v" + onWatch + "   ·   Newest: v" + newest; UpdateButtons(); });
            Say("Done! Quillsong v" + newest + " is on your watch. You can turn Wireless debugging OFF now.");
        });
    }

    /** Watch Vault, then lets it install apps on the watch by itself (no settings hunt on the watch). */
    void InstallVault()
    {
        Run(delegate
        {
            EnsureAdb();
            if (serial == null) serial = FindWatch();
            if (serial == null) throw new Exception("Can't reach the watch. Turn ON Wireless debugging on the watch, then press Check again.");
            if (vaultUrl == null) FindNewest();
            if (vaultUrl == null) throw new Exception("Couldn't find Watch Vault on GitHub. Check the internet and try again.");
            Say("Downloading Watch Vault v" + vaultNewest + "…");
            string apk = Path.Combine(home, "watchvault.apk");
            using (var wc = new WebClient()) { wc.Headers.Add("User-Agent", "QuillsongWatchInstaller"); wc.DownloadFile(vaultUrl, apk); }
            Say("Installing Watch Vault on the watch…");
            string output = AdbRun("-s " + serial + " install -r \"" + apk + "\"", 180000);
            if (!output.Contains("Success")) throw new Exception("The watch said: " + output.Trim());
            Shell("appops set " + VAULT_PKG + " REQUEST_INSTALL_PACKAGES allow");
            vaultOnWatch = vaultNewest;
            Ui(delegate { UpdateButtons(); });
            Say("Done! Watch Vault v" + vaultNewest + " is on your watch. From now on, install and update watch apps there. You can turn Wireless debugging OFF now.");
        });
    }

    string SavedIp() { return File.Exists(SavedFile) ? File.ReadAllText(SavedFile).Trim() : null; }

    void ConnectPort()
    {
        string port = portBox.Text.Trim(), ip = SavedIp();
        if (ip == null || !Regex.IsMatch(port, @"^\d{2,5}$")) { Say("Type the port: the numbers after the colon on the watch.", true); return; }
        Run(delegate
        {
            Say("Connecting to " + ip + ":" + port + "…");
            AdbRun("connect " + ip + ":" + port, 15000);
            System.Threading.Thread.Sleep(1000);
            if (Connected() == null) throw new Exception("No answer on port " + port + ". Check the number on the watch's Wireless debugging screen.");
        });
        Task.Run(delegate { System.Threading.Thread.Sleep(300); while (busy) System.Threading.Thread.Sleep(200); Ui(delegate { if (Connected() != null) Refresh2(); }); });
    }

    // ---------- first-time pairing ----------
    void Pair()
    {
        if (busy) return;
        var f = new Form { Text = "Connect a new watch", BackColor = BG, ForeColor = TEXT, Font = Font, FormBorderStyle = FormBorderStyle.FixedDialog,
            MaximizeBox = false, MinimizeBox = false, ClientSize = new Size(460, 330), StartPosition = FormStartPosition.CenterParent };
        f.Controls.Add(new Label { AutoSize = false, Size = new Size(420, 130), Location = new Point(20, 14), ForeColor = TEXT, Text =
            "On the watch:\n" +
            "1. Settings › Developer options › turn ON ADB debugging and Wireless debugging.\n" +
            "   (No Developer options? Settings › About watch › Software information, tap Software version 5 times.)\n" +
            "2. Open Wireless debugging › Pair new device.\n" +
            "3. Type what the watch shows here:" });
        f.Controls.Add(new Label { Text = "Address (like 192.168.1.20:37000)", ForeColor = MUTED, AutoSize = true, Location = new Point(20, 150) });
        var addr = new TextBox { Location = new Point(20, 172), Size = new Size(420, 28), BackColor = INPUT, ForeColor = TEXT, BorderStyle = BorderStyle.FixedSingle };
        f.Controls.Add(addr);
        f.Controls.Add(new Label { Text = "6-digit pairing code", ForeColor = MUTED, AutoSize = true, Location = new Point(20, 208) });
        var code = new TextBox { Location = new Point(20, 230), Size = new Size(200, 28), BackColor = INPUT, ForeColor = TEXT, BorderStyle = BorderStyle.FixedSingle };
        f.Controls.Add(code);
        var go = MakeButton("Connect", GOLDBTN, DARK, new Point(20, 276), new Size(420, 40), 11f);
        go.DialogResult = DialogResult.OK;
        f.Controls.Add(go);
        f.AcceptButton = go;
        if (f.ShowDialog(this) != DialogResult.OK) return;
        string a = addr.Text.Trim(), c = code.Text.Trim();
        Run(delegate
        {
            EnsureAdb();
            Say("Pairing with the watch…");
            string o = AdbRun("pair " + a + " " + c, 30000);
            if (!o.Contains("Successfully paired")) throw new Exception("Pairing didn't work: " + o.Trim() + " Check the address and code (they change each time) and try again.");
            File.WriteAllText(SavedFile, a.Split(':')[0]);
            Say("Paired! Connecting…");
            System.Threading.Thread.Sleep(3000);
            serial = FindWatch();
            if (serial == null) throw new Exception("Paired, but couldn't connect yet. Keep Wireless debugging open on the watch and press Check again.");
        });
        // show the result once pairing finished
        Task.Run(delegate { while (busy) System.Threading.Thread.Sleep(200); Ui(delegate { if (serial != null) Refresh2(); }); });
    }

    // ---------- adb ----------
    void EnsureAdb()
    {
        if (File.Exists(Adb)) return;
        Directory.CreateDirectory(home);
        Say("Getting the watch connection tool from Google (one time only)…");
        string zip = Path.Combine(home, "pt.zip");
        using (var wc = new WebClient()) wc.DownloadFile("https://dl.google.com/android/repository/platform-tools-latest-windows.zip", zip);
        ZipFile.ExtractToDirectory(zip, home);
        File.Delete(zip);
    }

    /** The watch's adb name: an already connected device, else connect to the remembered watch via its Wi-Fi announcement. */
    string FindWatch()
    {
        AdbRun("start-server", 20000);
        string s = Connected();
        if (s != null) return s;
        string ip = SavedIp();
        // the watch announces its connect address on the Wi-Fi (port changes each time Wireless debugging turns on)
        for (int i = 0; i < 3 && s == null; i++)
        {
            foreach (Match m in Regex.Matches(AdbRun("mdns services", 10000), @"_adb-tls-connect\._tcp\s+(\d+\.\d+\.\d+\.\d+:\d+)"))
            {
                string hostPort = m.Groups[1].Value;
                if (ip != null && !hostPort.StartsWith(ip + ":")) continue;
                AdbRun("connect " + hostPort, 15000);
            }
            System.Threading.Thread.Sleep(1500);
            s = Connected();
        }
        return s;
    }

    string Connected()
    {
        foreach (var line in AdbRun("devices", 10000).Split('\n'))
        {
            var parts = line.Trim().Split(new[] { '\t', ' ' }, StringSplitOptions.RemoveEmptyEntries);
            if (parts.Length >= 2 && parts[1] == "device") return parts[0];
        }
        return null;
    }

    string Shell(string cmd) { return AdbRun("-s " + serial + " shell " + cmd, 20000); }

    string AdbRun(string args, int timeoutMs)
    {
        var p = new Process();
        p.StartInfo = new ProcessStartInfo(Adb, args) { UseShellExecute = false, CreateNoWindow = true, RedirectStandardOutput = true, RedirectStandardError = true };
        p.Start();
        var err = p.StandardError.ReadToEndAsync();
        string o = p.StandardOutput.ReadToEnd();
        if (!p.WaitForExit(timeoutMs)) { try { p.Kill(); } catch { } }
        return o + err.Result;
    }

    // ---------- GitHub ----------
    void FindNewest()
    {
        try
        {
            string json;
            using (var wc = new WebClient()) { wc.Headers.Add("User-Agent", "QuillsongWatchInstaller"); json = wc.DownloadString(RELEASES); }
            // releases come newest first; take the first quillwatch one, and the first watchvault one
            var m = Regex.Match(json, "\"tag_name\"\\s*:\\s*\"quillwatch-v([^\"]+)\"");
            if (m.Success)
            {
                newest = m.Groups[1].Value;
                var u = Regex.Match(json, "\"browser_download_url\"\\s*:\\s*\"([^\"]*/quillwatch-v" + Regex.Escape(newest) + "/quillwatch\\.apk)\"");
                apkUrl = u.Success ? u.Groups[1].Value : "https://github.com/glickshulem-stack/apps/releases/download/quillwatch-v" + newest + "/quillwatch.apk";
            }
            var vm = Regex.Match(json, "\"tag_name\"\\s*:\\s*\"watchvault-v([^\"]+)\"");
            if (vm.Success)
            {
                vaultNewest = vm.Groups[1].Value;
                vaultUrl = "https://github.com/glickshulem-stack/apps/releases/download/watchvault-v" + vaultNewest + "/watchvault.apk";
            }
        }
        catch { }
    }
}
