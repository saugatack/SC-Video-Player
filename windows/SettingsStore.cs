using System;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;

namespace SCVideoPlayer
{
    public class PlayerSettings
    {
        public int SeekSeconds { get; set; } = 10;
        public double HoldSpaceSpeed { get; set; } = 2.0;
        public double DefaultSpeed { get; set; } = 1.0;
        public int VolumeStep { get; set; } = 5;
        public bool AutoResumeEnabled { get; set; } = true;
        public bool TrackpadVolumeEnabled { get; set; } = true;
        public bool InvertTrackpadVolume { get; set; } = false;
    }

    public static class SettingsStore
    {
        private static readonly string SettingsPath = Path.Combine(
            Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData),
            "SCVideoPlayer",
            "settings.ini"
        );

        public static PlayerSettings Load()
        {
            var s = new PlayerSettings();
            try
            {
                if (!File.Exists(SettingsPath)) return s;
                foreach (var raw in File.ReadAllLines(SettingsPath))
                {
                    int eq = raw.IndexOf('=');
                    if (eq <= 0) continue;
                    string key = raw.Substring(0, eq).Trim();
                    string val = raw.Substring(eq + 1).Trim();

                    switch (key)
                    {
                        case "SeekSeconds":
                            if (int.TryParse(val, NumberStyles.Integer, CultureInfo.InvariantCulture, out int sec))
                                s.SeekSeconds = Math.Max(1, Math.Min(300, sec));
                            break;
                        case "HoldSpaceSpeed":
                            if (double.TryParse(val, NumberStyles.Float, CultureInfo.InvariantCulture, out double hs))
                                s.HoldSpaceSpeed = Math.Max(1.25, Math.Min(4.0, hs));
                            break;
                        case "DefaultSpeed":
                            if (double.TryParse(val, NumberStyles.Float, CultureInfo.InvariantCulture, out double ds))
                                s.DefaultSpeed = Math.Max(0.25, Math.Min(4.0, ds));
                            break;
                        case "VolumeStep":
                            if (int.TryParse(val, NumberStyles.Integer, CultureInfo.InvariantCulture, out int vs))
                                s.VolumeStep = Math.Max(1, Math.Min(25, vs));
                            break;
                        case "AutoResumeEnabled":
                            if (bool.TryParse(val, out bool ar)) s.AutoResumeEnabled = ar;
                            break;
                        case "TrackpadVolumeEnabled":
                            if (bool.TryParse(val, out bool tv)) s.TrackpadVolumeEnabled = tv;
                            break;
                        case "InvertTrackpadVolume":
                            if (bool.TryParse(val, out bool iv)) s.InvertTrackpadVolume = iv;
                            break;
                    }
                }
            }
            catch { }
            return s;
        }

        public static void Save(PlayerSettings s)
        {
            try
            {
                string dir = Path.GetDirectoryName(SettingsPath);
                if (!string.IsNullOrEmpty(dir)) Directory.CreateDirectory(dir);
                var lines = new List<string>
                {
                    "SeekSeconds=" + s.SeekSeconds.ToString(CultureInfo.InvariantCulture),
                    "HoldSpaceSpeed=" + s.HoldSpaceSpeed.ToString("0.##", CultureInfo.InvariantCulture),
                    "DefaultSpeed=" + s.DefaultSpeed.ToString("0.##", CultureInfo.InvariantCulture),
                    "VolumeStep=" + s.VolumeStep.ToString(CultureInfo.InvariantCulture),
                    "AutoResumeEnabled=" + s.AutoResumeEnabled.ToString(),
                    "TrackpadVolumeEnabled=" + s.TrackpadVolumeEnabled.ToString(),
                    "InvertTrackpadVolume=" + s.InvertTrackpadVolume.ToString()
                };
                File.WriteAllLines(SettingsPath, lines);
            }
            catch { }
        }
    }

    public class SettingsDialog : Window
    {
        public PlayerSettings Result { get; private set; }

        private readonly ComboBox _cmbSeek;
        private readonly TextBox _txtCustomSeek;
        private readonly ComboBox _cmbHoldSpeed;
        private readonly ComboBox _cmbDefaultSpeed;
        private readonly ComboBox _cmbVolStep;
        private readonly CheckBox _chkAutoResume;
        private readonly CheckBox _chkTrackpadVol;
        private readonly CheckBox _chkInvertTrackpad;

        public SettingsDialog(PlayerSettings current)
        {
            Title = "SC Video Player — Settings";
            Width = 440;
            SizeToContent = SizeToContent.Height;
            ResizeMode = ResizeMode.NoResize;
            WindowStartupLocation = WindowStartupLocation.CenterOwner;
            Background = new SolidColorBrush((Color)ColorConverter.ConvertFromString("#151924"));
            Foreground = Brushes.White;

            var root = new StackPanel { Margin = new Thickness(18) };

            root.Children.Add(new TextBlock
            {
                Text = "Playback & Controls Settings",
                FontSize = 17,
                FontWeight = FontWeights.Bold,
                Foreground = new SolidColorBrush((Color)ColorConverter.ConvertFromString("#29B6F6")),
                Margin = new Thickness(0, 0, 0, 14)
            });

            // Seek step row
            _cmbSeek = new ComboBox { Width = 120 };
            int[] presets = { 3, 5, 10, 15, 20, 30, 60 };
            int presetIdx = -1;
            for (int i = 0; i < presets.Length; i++)
            {
                _cmbSeek.Items.Add(new ComboBoxItem { Content = presets[i] + " sec", Tag = presets[i] });
                if (presets[i] == current.SeekSeconds) presetIdx = i;
            }
            _cmbSeek.Items.Add(new ComboBoxItem { Content = "Custom...", Tag = -1 });
            _cmbSeek.SelectedIndex = presetIdx >= 0 ? presetIdx : presets.Length;

            _txtCustomSeek = new TextBox
            {
                Width = 65,
                Margin = new Thickness(8, 0, 0, 0),
                Text = current.SeekSeconds.ToString(CultureInfo.InvariantCulture),
                Visibility = presetIdx >= 0 ? Visibility.Collapsed : Visibility.Visible
            };
            _cmbSeek.SelectionChanged += (s, e) =>
            {
                if (_cmbSeek.SelectedItem is ComboBoxItem ci && ci.Tag is int v)
                {
                    _txtCustomSeek.Visibility = v < 0 ? Visibility.Visible : Visibility.Collapsed;
                    if (v > 0) _txtCustomSeek.Text = v.ToString(CultureInfo.InvariantCulture);
                }
            };

            var seekPanel = new StackPanel { Orientation = Orientation.Horizontal };
            seekPanel.Children.Add(_cmbSeek);
            seekPanel.Children.Add(_txtCustomSeek);
            root.Children.Add(MakeRow("Left / Right Arrow Skip:", seekPanel));

            // Hold Space speed
            _cmbHoldSpeed = new ComboBox { Width = 120 };
            double[] holdSpeeds = { 1.5, 2.0, 2.5, 3.0, 4.0 };
            for (int i = 0; i < holdSpeeds.Length; i++)
            {
                _cmbHoldSpeed.Items.Add(new ComboBoxItem { Content = holdSpeeds[i].ToString("0.##", CultureInfo.InvariantCulture) + "x", Tag = holdSpeeds[i] });
                if (Math.Abs(holdSpeeds[i] - current.HoldSpaceSpeed) < 0.01) _cmbHoldSpeed.SelectedIndex = i;
            }
            if (_cmbHoldSpeed.SelectedIndex < 0) _cmbHoldSpeed.SelectedIndex = 1;
            root.Children.Add(MakeRow("Hold Space Key Speed:", _cmbHoldSpeed));

            // Default speed
            _cmbDefaultSpeed = new ComboBox { Width = 120 };
            double[] defSpeeds = { 0.5, 0.75, 1.0, 1.25, 1.5, 1.75, 2.0 };
            for (int i = 0; i < defSpeeds.Length; i++)
            {
                _cmbDefaultSpeed.Items.Add(new ComboBoxItem { Content = defSpeeds[i].ToString("0.##", CultureInfo.InvariantCulture) + "x", Tag = defSpeeds[i] });
                if (Math.Abs(defSpeeds[i] - current.DefaultSpeed) < 0.01) _cmbDefaultSpeed.SelectedIndex = i;
            }
            if (_cmbDefaultSpeed.SelectedIndex < 0) _cmbDefaultSpeed.SelectedIndex = 2;
            root.Children.Add(MakeRow("Default Playback Speed:", _cmbDefaultSpeed));

            // Volume step
            _cmbVolStep = new ComboBox { Width = 120 };
            int[] volSteps = { 2, 5, 10, 15 };
            for (int i = 0; i < volSteps.Length; i++)
            {
                _cmbVolStep.Items.Add(new ComboBoxItem { Content = volSteps[i] + "%", Tag = volSteps[i] });
                if (volSteps[i] == current.VolumeStep) _cmbVolStep.SelectedIndex = i;
            }
            if (_cmbVolStep.SelectedIndex < 0) _cmbVolStep.SelectedIndex = 1;
            root.Children.Add(MakeRow("Volume Step (Keys / Trackpad):", _cmbVolStep));

            // Checkboxes
            _chkAutoResume = MakeCheck("Remember playback position after restart / shutdown", current.AutoResumeEnabled);
            _chkTrackpadVol = MakeCheck("Two-finger trackpad swipe up/down changes volume", current.TrackpadVolumeEnabled);
            _chkInvertTrackpad = MakeCheck("Reverse trackpad volume swipe direction", current.InvertTrackpadVolume);
            root.Children.Add(_chkAutoResume);
            root.Children.Add(_chkTrackpadVol);
            root.Children.Add(_chkInvertTrackpad);

            // Shortcuts reference
            root.Children.Add(new TextBlock
            {
                Text = "Shortcuts: Space (Tap: Play/Pause | Hold: 2x) • Left/Right (Skip) • C (Audio) • V (Subtitles) • [ / ] (Speed) • Up/Down or Trackpad Swipe (Volume) • L (Lock)",
                TextWrapping = TextWrapping.Wrap,
                Foreground = new SolidColorBrush((Color)ColorConverter.ConvertFromString("#B0BEC5")),
                FontSize = 11.5,
                Margin = new Thickness(0, 10, 0, 14)
            });

            // Action buttons
            var btnRow = new DockPanel { LastChildFill = false };
            var btnClearResume = new Button { Content = "Clear Resume History", Padding = new Thickness(10, 5, 10, 5) };
            btnClearResume.Click += (s, e) =>
            {
                try
                {
                    string p = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "SCVideoPlayer", "resume.tsv");
                    if (File.Exists(p)) File.Delete(p);
                    MessageBox.Show("Saved playback resume history cleared.", "SC Video Player", MessageBoxButton.OK, MessageBoxImage.Information);
                }
                catch { }
            };
            DockPanel.SetDock(btnClearResume, Dock.Left);
            btnRow.Children.Add(btnClearResume);

            var rightBtns = new StackPanel { Orientation = Orientation.Horizontal };
            var btnCancel = new Button { Content = "Cancel", Width = 78, Padding = new Thickness(8, 5, 8, 5), Margin = new Thickness(0, 0, 8, 0) };
            btnCancel.Click += (s, e) => { DialogResult = false; Close(); };

            var btnSave = new Button { Content = "Save", Width = 78, Padding = new Thickness(8, 5, 8, 5), IsDefault = true };
            btnSave.Click += BtnSave_Click;

            rightBtns.Children.Add(btnCancel);
            rightBtns.Children.Add(btnSave);
            DockPanel.SetDock(rightBtns, Dock.Right);
            btnRow.Children.Add(rightBtns);

            root.Children.Add(btnRow);
            Content = root;
        }

        private static Grid MakeRow(string label, UIElement control)
        {
            var g = new Grid { Margin = new Thickness(0, 0, 0, 10) };
            g.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            g.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });

            var tb = new TextBlock { Text = label, VerticalAlignment = VerticalAlignment.Center, Foreground = Brushes.White };
            Grid.SetColumn(tb, 0);
            Grid.SetColumn(control, 1);
            g.Children.Add(tb);
            g.Children.Add(control);
            return g;
        }

        private static CheckBox MakeCheck(string text, bool isChecked)
        {
            return new CheckBox
            {
                Content = text,
                IsChecked = isChecked,
                Foreground = Brushes.White,
                Margin = new Thickness(0, 4, 0, 4)
            };
        }

        private void BtnSave_Click(object sender, RoutedEventArgs e)
        {
            int seekSec = 10;
            if (_cmbSeek.SelectedItem is ComboBoxItem ci && ci.Tag is int preset && preset > 0)
            {
                seekSec = preset;
            }
            else if (int.TryParse(_txtCustomSeek.Text.Trim(), NumberStyles.Integer, CultureInfo.InvariantCulture, out int custom))
            {
                seekSec = Math.Max(1, Math.Min(300, custom));
            }

            double holdSpd = (_cmbHoldSpeed.SelectedItem is ComboBoxItem hs && hs.Tag is double d1) ? d1 : 2.0;
            double defSpd = (_cmbDefaultSpeed.SelectedItem is ComboBoxItem ds && ds.Tag is double d2) ? d2 : 1.0;
            int volStep = (_cmbVolStep.SelectedItem is ComboBoxItem vs && vs.Tag is int v1) ? v1 : 5;

            Result = new PlayerSettings
            {
                SeekSeconds = seekSec,
                HoldSpaceSpeed = holdSpd,
                DefaultSpeed = defSpd,
                VolumeStep = volStep,
                AutoResumeEnabled = _chkAutoResume.IsChecked == true,
                TrackpadVolumeEnabled = _chkTrackpadVol.IsChecked == true,
                InvertTrackpadVolume = _chkInvertTrackpad.IsChecked == true
            };
            DialogResult = true;
            Close();
        }
    }
}
