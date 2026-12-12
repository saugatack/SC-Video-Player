using System;
using System.Collections.Generic;
using System.Globalization;
using System.IO;

namespace SCVideoPlayer
{
    public static class ResumeStore
    {
        private static readonly string StorePath = Path.Combine(
            Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData),
            "SCVideoPlayer",
            "resume.tsv"
        );

        private static Dictionary<string, double> LoadAll()
        {
            var map = new Dictionary<string, double>(StringComparer.OrdinalIgnoreCase);
            try
            {
                if (!File.Exists(StorePath)) return map;
                foreach (var line in File.ReadAllLines(StorePath))
                {
                    var parts = line.Split('\t');
                    if (parts.Length == 2 && double.TryParse(parts[1], NumberStyles.Float, CultureInfo.InvariantCulture, out double sec))
                    {
                        map[parts[0]] = sec;
                    }
                }
            }
            catch { }
            return map;
        }

        public static double GetPosition(string filePath)
        {
            if (string.IsNullOrWhiteSpace(filePath)) return 0.0;
            var map = LoadAll();
            return map.TryGetValue(filePath, out double sec) ? sec : 0.0;
        }

        public static void SavePosition(string filePath, double positionSec, double durationSec)
        {
            if (string.IsNullOrWhiteSpace(filePath)) return;
            try
            {
                var dir = Path.GetDirectoryName(StorePath);
                if (!string.IsNullOrEmpty(dir)) Directory.CreateDirectory(dir);
                var map = LoadAll();
                double effective = (durationSec > 15.0 && positionSec >= durationSec - 4.0) ? 0.0 : Math.Max(0.0, positionSec);
                map[filePath] = effective;

                var lines = new List<string>(map.Count);
                foreach (var kv in map)
                {
                    lines.Add(kv.Key + "\t" + kv.Value.ToString("0.##", CultureInfo.InvariantCulture));
                }
                File.WriteAllLines(StorePath, lines);
            }
            catch { }
        }
    }
}
