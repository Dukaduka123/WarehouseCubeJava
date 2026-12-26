// The single-file WarehouseCube.exe: carries the whole application (program and Java runtime)
// as an embedded archive, unpacks it once per version into the user's local application data
// and starts it. Nothing is installed and no other software is needed.
using System;
using System.Diagnostics;
using System.IO;
using System.IO.Compression;
using System.Reflection;
using System.Security.Cryptography;
using System.Text;
using System.Windows.Forms;

internal static class SingleFile
{
    [STAThread]
    private static int Main(string[] args)
    {
        try
        {
            Assembly self = Assembly.GetExecutingAssembly();
            string id;
            using (Stream payload = self.GetManifestResourceStream("payload.zip"))
            using (SHA256 sha = SHA256.Create())
            {
                id = BitConverter.ToString(sha.ComputeHash(payload)).Replace("-", "").Substring(0, 16).ToLowerInvariant();
            }
            string home = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
                                       "WarehouseCube-SingleFile", "program");
            string dir = Path.Combine(home, id);
            string exe = Path.Combine(dir, "WarehouseCube", "WarehouseCube.exe");
            string done = Path.Combine(dir, ".complete");
            if (!File.Exists(done) || !File.Exists(exe))
            {
                if (Directory.Exists(dir)) Directory.Delete(dir, true);
                string temp = dir + ".tmp-" + Process.GetCurrentProcess().Id;
                if (Directory.Exists(temp)) Directory.Delete(temp, true);
                Directory.CreateDirectory(temp);
                using (Stream payload = self.GetManifestResourceStream("payload.zip"))
                using (ZipArchive zip = new ZipArchive(payload, ZipArchiveMode.Read))
                {
                    zip.ExtractToDirectory(temp);
                }
                try { Directory.Move(temp, dir); }
                catch (IOException) { if (!File.Exists(exe)) throw; }   // another start of the program was faster
                File.WriteAllText(done, DateTime.UtcNow.ToString("o"));
                RemoveOlder(home, id);
            }
            StringBuilder line = new StringBuilder();
            foreach (string a in args)
            {
                if (line.Length > 0) line.Append(' ');
                line.Append('"').Append(a.Replace("\"", "\\\"")).Append('"');
            }
            ProcessStartInfo start = new ProcessStartInfo(exe, line.ToString());
            start.UseShellExecute = false;
            start.WorkingDirectory = Environment.CurrentDirectory;
            using (Process p = Process.Start(start))
            {
                p.WaitForExit();
                return p.ExitCode;
            }
        }
        catch (Exception e)
        {
            MessageBox.Show("WarehouseCube could not start.\n\n" + e.Message, "WarehouseCube",
                            MessageBoxButtons.OK, MessageBoxIcon.Error);
            return 1;
        }
    }

    // Earlier versions unpacked by this program are removed when they are not running.
    private static void RemoveOlder(string home, string keep)
    {
        try
        {
            foreach (string d in Directory.GetDirectories(home))
            {
                if (Path.GetFileName(d) == keep) continue;
                try { Directory.Delete(d, true); } catch (Exception) { }
            }
        }
        catch (Exception) { }
    }
}
