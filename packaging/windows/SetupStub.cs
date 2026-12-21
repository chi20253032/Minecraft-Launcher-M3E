// M3E Launcher setup bootstrapper.
//
// A single .exe that carries the launcher's app folder as a zip appended to its end. It unpacks that zip to a
// temporary folder and starts "M3E Launcher.exe --setup", which shows the M3E (Compose) setup wizard. When the
// wizard closes, the temporary folder is removed. Built on the CI runner with the .NET Framework compiler (csc),
// which every Windows 10/11 machine can run without installing anything.
//
// Layout: [this exe][zip payload][payload length: int64][magic "M3ESETUP"]
using System;
using System.Diagnostics;
using System.Drawing;
using System.IO;
using System.IO.Compression;
using System.Text;
using System.Threading;
using System.Windows.Forms;

[assembly: System.Reflection.AssemblyTitle("M3E Launcher Setup")]
[assembly: System.Reflection.AssemblyProduct("M3E Launcher")]

static class SetupStub
{
    const string Magic = "M3ESETUP";

    [STAThread]
    static int Main(string[] args)
    {
        Application.EnableVisualStyles();
        string temp = Path.Combine(Path.GetTempPath(), "M3ESetup-" + Guid.NewGuid().ToString("N"));
        string error = null;
        string exe = null;

        var form = new Form
        {
            Text = "M3E Launcher Setup",
            FormBorderStyle = FormBorderStyle.FixedDialog,
            MaximizeBox = false, MinimizeBox = false,
            StartPosition = FormStartPosition.CenterScreen,
            ClientSize = new Size(380, 96),
            Font = SystemFonts.MessageBoxFont,
            BackColor = Color.FromArgb(0xFE, 0xF7, 0xFF),
        };
        form.Controls.Add(new Label { Text = "セットアップを準備しています…", AutoSize = true, Location = new Point(20, 20) });
        form.Controls.Add(new ProgressBar { Style = ProgressBarStyle.Marquee, Location = new Point(20, 52), Size = new Size(340, 16) });
        form.Shown += delegate
        {
            new Thread(delegate ()
            {
                try { exe = Extract(temp); }
                catch (Exception e) { error = e.Message; }
                form.BeginInvoke((Action)form.Close);
            }) { IsBackground = true }.Start();
        };
        Application.Run(form);

        if (error != null || exe == null)
        {
            if (Array.IndexOf(args, "--silent") < 0) MessageBox.Show("セットアップの展開に失敗しました。\n" + (error ?? "launcher not found"), "M3E Launcher Setup", MessageBoxButtons.OK, MessageBoxIcon.Error);
            TryDelete(temp);
            return 1;
        }
        var p = Process.Start(new ProcessStartInfo(exe, "--setup" + Pass(args)) { UseShellExecute = false, WorkingDirectory = Path.GetDirectoryName(exe) });
        p.WaitForExit();
        TryDelete(temp);
        return p.ExitCode;
    }

    // Extra arguments (--silent, --dir=...) are handed to the launcher's setup
    static string Pass(string[] args)
    {
        var sb = new StringBuilder();
        foreach (var a in args) sb.Append(" \"").Append(a.TrimEnd('\\')).Append('"');
        return sb.ToString();
    }

    static string Extract(string temp)
    {
        string self = Process.GetCurrentProcess().MainModule.FileName;
        using (var fs = new FileStream(self, FileMode.Open, FileAccess.Read, FileShare.Read))
        {
            var trailer = new byte[16];
            fs.Seek(-16, SeekOrigin.End);
            fs.Read(trailer, 0, 16);
            if (Encoding.ASCII.GetString(trailer, 8, 8) != Magic) throw new InvalidDataException("payload missing");
            long length = BitConverter.ToInt64(trailer, 0);
            fs.Seek(fs.Length - 16 - length, SeekOrigin.Begin);
            Directory.CreateDirectory(temp);
            string zip = Path.Combine(temp, "payload.zip");
            using (var o = File.Create(zip))
            {
                var buf = new byte[1 << 20];
                long left = length;
                while (left > 0)
                {
                    int n = fs.Read(buf, 0, (int)Math.Min(buf.Length, left));
                    if (n <= 0) throw new EndOfStreamException();
                    o.Write(buf, 0, n);
                    left -= n;
                }
            }
            ZipFile.ExtractToDirectory(zip, temp);
            File.Delete(zip);
        }
        foreach (var f in Directory.GetFiles(temp, "M3E Launcher.exe", SearchOption.AllDirectories)) return f;
        return null;
    }

    static void TryDelete(string dir)
    {
        for (int i = 0; i < 10; i++)
        {
            try { if (Directory.Exists(dir)) Directory.Delete(dir, true); return; }
            catch { Thread.Sleep(500); }
        }
    }
}
