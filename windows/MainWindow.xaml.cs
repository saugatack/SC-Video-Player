using System;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using System.Linq;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Threading;
using Microsoft.Win32;

namespace SCVideoPlayer
{
    public partial class MainWindow : Window
    {
        private static readonly string[] VideoExts = { ".webm", ".mp4", ".mkv", ".avi", ".mov", ".flv", ".wmv", ".m4v", ".ts", ".3gp", ".mpg", ".mpeg", ".ogv", ".vob" };
        private static readonly string[] SubExts = { ".srt", ".ass", ".ssa", ".vtt", ".sub" };

        private MpvPlayer _mpv;
        private PlayerSettings _settings;
        private readonly DispatcherTimer _uiTimer;
        private readonly DispatcherTimer _spaceHoldTimer;
        private DispatcherTimer _sleepTimer;
        private readonly Random _rng = new Random();

        private List<string> _playlist = new List<string>();
        private int _currentIndex = -1;
        private bool _isDraggingSeek;
        private bool _isLocked;
        private bool _isFullscreen;
        private WindowState _prevWindowState;
        private int _repeatMode; // 0=OFF, 1=LOOP_ONE, 2=REPEAT_ALL, 3=SHUFFLE
        private int _aspectMode; // 0=FIT, 1=CROP, 2=STRETCH, 3=100%
        private bool _eofHandled;
        private bool _updatingSpeedCombo;
        private int _autoSaveTickCount;

        // Space tap (Play/Pause) vs Space hold (2x speed)
        private bool _spaceDown;
        private bool _spaceHeld2x;
        private double _speedBeforeHold = 1.0;

        // Smooth volume accumulator for laptop precision trackpads
        private double _preciseVolume = 100.0;

        public MainWindow(string initialFile = null)
        {
            InitializeComponent();
            _settings = SettingsStore.Load();

            _uiTimer = new DispatcherTimer { Interval = TimeSpan.FromMilliseconds(350) };
            _uiTimer.Tick += UiTimer_Tick;

            _spaceHoldTimer = new DispatcherTimer { Interval = TimeSpan.FromMilliseconds(240) };
            _spaceHoldTimer.Tick += SpaceHoldTimer_Tick;

            if (Application.Current != null)
            {
                Application.Current.SessionEnding += (s, args) => SaveCurrentResume();
            }

            Loaded += (s, e) =>
            {
                ApplySettingsToUi();
                try
                {
                    _mpv = new MpvPlayer(MpvPanel.Handle);
                    MpvPanel.MouseDoubleClick += MpvPanel_MouseDoubleClick;
                    MpvPanel.MouseWheel += MpvPanel_MouseWheel;
                    MpvPanel.MouseDown += (ms, me) => Dispatcher.BeginInvoke(new Action(() =>
                    {
                        Activate();
                        Keyboard.Focus(RootGrid);
                    }));
                    _uiTimer.Start();
                    Keyboard.Focus(RootGrid);

                    if (!string.IsNullOrEmpty(initialFile) && File.Exists(initialFile))
                    {
                        LoadFileWithFolderPlaylist(initialFile);
                    }
                }
                catch (Exception ex)
                {
                    MessageBox.Show(
                        ex.Message + "\n\nFor Windows 7/8, place a Win7-compatible libmpv-2.dll next to SCVideoPlayer.exe.",
                        "SC Video Player",
                        MessageBoxButton.OK,
                        MessageBoxImage.Error
                    );
                }
            };
        }

        private void ApplySettingsToUi()
        {
            BtnBack10.Content = "-" + _settings.SeekSeconds + "s";
            BtnFwd10.Content = "+" + _settings.SeekSeconds + "s";
            SelectSpeedInCombo(_settings.DefaultSpeed);
        }

        private void SelectSpeedInCombo(double speed)
        {
            _updatingSpeedCombo = true;
            try
            {
                foreach (var item in CmbSpeed.Items)
                {
                    if (item is ComboBoxItem cbi &&
                        double.TryParse(cbi.Tag?.ToString(), NumberStyles.Float, CultureInfo.InvariantCulture, out double val) &&
                        Math.Abs(val - speed) < 0.01)
                    {
                        CmbSpeed.SelectedItem = cbi;
                        break;
                    }
                }
            }
            finally
            {
                _updatingSpeedCombo = false;
            }
        }

        private void UpdateStatus(string text, bool showOsd = false)
        {
            TxtStatus.Text = text;
            if (showOsd) _mpv?.ShowOsd(text);
        }

        private void SpaceHoldTimer_Tick(object sender, EventArgs e)
        {
            _spaceHoldTimer.Stop();
            if (_spaceDown && !_isLocked && _mpv != null)
            {
                _spaceHeld2x = true;
                _speedBeforeHold = _mpv.GetDouble("speed", _settings.DefaultSpeed);
                _mpv.SetSpeed(_settings.HoldSpaceSpeed);
                UpdateStatus($"⏩ {_settings.HoldSpaceSpeed:0.##}x Speed (Holding Space)", showOsd: true);
            }
        }

        private void CancelSpaceHoldIfNeeded()
        {
            _spaceHoldTimer.Stop();
            if (_spaceHeld2x)
            {
                _spaceHeld2x = false;
                _mpv?.SetSpeed(_speedBeforeHold);
                UpdateStatus($"Speed {_speedBeforeHold:0.##}x", showOsd: true);
            }
            _spaceDown = false;
        }

        private void MpvPanel_MouseDoubleClick(object sender, System.Windows.Forms.MouseEventArgs e)
        {
            if (_isLocked || _mpv == null) return;
            int third = Math.Max(1, MpvPanel.Width / 3);
            if (e.X < third)
            {
                _mpv.SeekRelative(-_settings.SeekSeconds);
                UpdateStatus($"⏪ -{_settings.SeekSeconds}s", showOsd: true);
            }
            else if (e.X > third * 2)
            {
                _mpv.SeekRelative(_settings.SeekSeconds);
                UpdateStatus($"⏩ +{_settings.SeekSeconds}s", showOsd: true);
            }
            else
            {
                ToggleFullscreen();
            }
        }

        private void MpvPanel_MouseWheel(object sender, System.Windows.Forms.MouseEventArgs e)
        {
            HandleVolumeWheel(e.Delta);
        }

        private void Window_PreviewMouseWheel(object sender, MouseWheelEventArgs e)
        {
            if (!_settings.TrackpadVolumeEnabled || _isLocked || _mpv == null) return;
            HandleVolumeWheel(e.Delta);
            e.Handled = true;
        }

        private void HandleVolumeWheel(int wheelDelta)
        {
            if (!_settings.TrackpadVolumeEnabled || _isLocked || _mpv == null || wheelDelta == 0) return;
            double dir = _settings.InvertTrackpadVolume ? -1.0 : 1.0;
            // Works smoothly for both precision laptop trackpad swipes and mouse wheels
            double delta = (wheelDelta / 120.0) * _settings.VolumeStep * dir;
            _preciseVolume = Math.Max(0.0, Math.Min(200.0, _preciseVolume + delta));
            VolSlider.Value = _preciseVolume;
        }

        private void UiTimer_Tick(object sender, EventArgs e)
        {
            if (_mpv == null) return;
            double pos = _mpv.GetDouble("time-pos", 0.0);
            double dur = _mpv.GetDouble("duration", 0.0);

            if (!_isDraggingSeek)
            {
                TxtCurTime.Text = FormatSec(pos);
                TxtDurTime.Text = FormatSec(dur);
                if (dur > 0.1)
                {
                    SeekSlider.Value = Math.Max(0, Math.Min(1000, (pos / dur) * 1000.0));
                }
            }

            // Auto-save resume position every ~5 seconds so even sudden shutdowns never lose progress
            _autoSaveTickCount++;
            if (_autoSaveTickCount >= 14)
            {
                _autoSaveTickCount = 0;
                SaveCurrentResume();
            }

            bool eof = _mpv.GetFlag("eof-reached", false);
            if (eof && !_eofHandled)
            {
                _eofHandled = true;
                SaveCurrentResume();
                HandleTrackEnded();
            }
            else if (!eof)
            {
                _eofHandled = false;
            }
        }

        private void LoadFileWithFolderPlaylist(string filePath)
        {
            SaveCurrentResume();
            string dir = Path.GetDirectoryName(filePath);
            if (!string.IsNullOrEmpty(dir) && Directory.Exists(dir))
            {
                _playlist = Directory.GetFiles(dir)
                    .Where(f => VideoExts.Contains(Path.GetExtension(f).ToLowerInvariant()))
                    .OrderBy(f => f, StringComparer.OrdinalIgnoreCase)
                    .ToList();
                _currentIndex = _playlist.FindIndex(f => string.Equals(f, filePath, StringComparison.OrdinalIgnoreCase));
            }
            if (_currentIndex < 0)
            {
                _playlist = new List<string> { filePath };
                _currentIndex = 0;
            }
            PlayIndex(_currentIndex);
        }

        private void PlayIndex(int idx)
        {
            if (_mpv == null || idx < 0 || idx >= _playlist.Count) return;
            _currentIndex = idx;
            _eofHandled = false;
            string path = _playlist[idx];
            double resume = _settings.AutoResumeEnabled ? ResumeStore.GetPosition(path) : 0.0;
            _mpv.LoadFile(path, resume);
            _mpv.SetSpeed(_settings.DefaultSpeed);
            SelectSpeedInCombo(_settings.DefaultSpeed);

            string name = Path.GetFileName(path);
            Title = "SC Video Player — " + name;
            if (resume > 2.0)
            {
                UpdateStatus($"Resumed at {FormatSec(resume)} — {name}", showOsd: true);
            }
            else
            {
                UpdateStatus(name, showOsd: false);
            }
            Keyboard.Focus(RootGrid);
        }

        private void HandleTrackEnded()
        {
            if (_repeatMode == 1)
            {
                _mpv.SeekAbsolute(0);
                _mpv.SetPaused(false);
            }
            else if (_repeatMode == 2 && _playlist.Count > 0)
            {
                PlayIndex((_currentIndex + 1) % _playlist.Count);
            }
            else if (_repeatMode == 3 && _playlist.Count > 0)
            {
                PlayIndex(_rng.Next(_playlist.Count));
            }
            else if (_currentIndex + 1 < _playlist.Count)
            {
                PlayIndex(_currentIndex + 1);
            }
        }

        private void SaveCurrentResume()
        {
            if (!_settings.AutoResumeEnabled || _mpv == null || _currentIndex < 0 || _currentIndex >= _playlist.Count) return;
            double pos = _mpv.GetDouble("time-pos", -1.0);
            double dur = _mpv.GetDouble("duration", 0.0);
            if (pos >= 2.0 || (dur > 15.0 && pos >= dur - 4.0))
            {
                ResumeStore.SavePosition(_playlist[_currentIndex], pos, dur);
            }
        }

        private void CycleAudioWithFeedback()
        {
            if (_mpv == null) return;
            _mpv.CycleAudio();
            string aid = _mpv.GetString("aid", "auto");
            UpdateStatus(aid == "no" ? "Audio: Off" : $"Audio Track: #{aid}", showOsd: true);
        }

        private void CycleSubtitleWithFeedback()
        {
            if (_mpv == null) return;
            _mpv.CycleSubtitle();
            string sid = _mpv.GetString("sid", "no");
            UpdateStatus(sid == "no" ? "Subtitles: Off" : $"Subtitle Track: #{sid}", showOsd: true);
        }

        private void AdjustSpeedBy(double delta)
        {
            if (_mpv == null) return;
            double cur = _mpv.GetDouble("speed", 1.0);
            double next = Math.Max(0.25, Math.Min(4.0, Math.Round((cur + delta) * 4.0) / 4.0));
            _mpv.SetSpeed(next);
            SelectSpeedInCombo(next);
            UpdateStatus($"Speed {next:0.##}x", showOsd: true);
        }

        private void BtnSettings_Click(object sender, RoutedEventArgs e)
        {
            if (_isLocked) return;
            var dlg = new SettingsDialog(_settings) { Owner = this };
            if (dlg.ShowDialog() == true && dlg.Result != null)
            {
                _settings = dlg.Result;
                SettingsStore.Save(_settings);
                ApplySettingsToUi();
                UpdateStatus($"Settings saved (Skip: {_settings.SeekSeconds}s, Hold: {_settings.HoldSpaceSpeed:0.##}x)", showOsd: true);
            }
            Keyboard.Focus(RootGrid);
        }

        private void BtnOpen_Click(object sender, RoutedEventArgs e)
        {
            if (_isLocked) return;
            var dlg = new OpenFileDialog
            {
                Title = "Open Video",
                Filter = "Video Files|*.webm;*.mp4;*.mkv;*.avi;*.mov;*.flv;*.wmv;*.m4v;*.ts;*.3gp|All Files|*.*"
            };
            if (dlg.ShowDialog() == true) LoadFileWithFolderPlaylist(dlg.FileName);
            Keyboard.Focus(RootGrid);
        }

        private void BtnLoadSub_Click(object sender, RoutedEventArgs e)
        {
            if (_isLocked || _mpv == null) return;
            var dlg = new OpenFileDialog
            {
                Title = "Load External Subtitle",
                Filter = "Subtitle Files|*.srt;*.ass;*.ssa;*.vtt;*.sub|All Files|*.*"
            };
            if (dlg.ShowDialog() == true)
            {
                _mpv.AddSubtitle(dlg.FileName);
                UpdateStatus("Subtitle: " + Path.GetFileName(dlg.FileName), showOsd: true);
            }
            Keyboard.Focus(RootGrid);
        }

        private void BtnSubCycle_Click(object sender, RoutedEventArgs e) { if (!_isLocked) CycleSubtitleWithFeedback(); Keyboard.Focus(RootGrid); }
        private void BtnAudioCycle_Click(object sender, RoutedEventArgs e) { if (!_isLocked) CycleAudioWithFeedback(); Keyboard.Focus(RootGrid); }
        private void BtnAbLoop_Click(object sender, RoutedEventArgs e) { if (!_isLocked) { _mpv?.ToggleAbLoop(); UpdateStatus("Toggled A-B Loop", showOsd: true); } Keyboard.Focus(RootGrid); }

        private void BtnScreenshot_Click(object sender, RoutedEventArgs e)
        {
            if (_isLocked || _mpv == null) return;
            string picDir = Environment.GetFolderPath(Environment.SpecialFolder.MyPictures);
            string outFile = Path.Combine(picDir, $"SC_Shot_{DateTime.Now:yyyyMMdd_HHmmss}.png");
            _mpv.Screenshot(outFile);
            UpdateStatus("Saved screenshot: " + Path.GetFileName(outFile), showOsd: true);
            Keyboard.Focus(RootGrid);
        }

        private void BtnPinTop_Click(object sender, RoutedEventArgs e)
        {
            if (_isLocked) return;
            Topmost = !Topmost;
            BtnPinTop.Content = Topmost ? "PiP: ON" : "PiP / Top";
            Keyboard.Focus(RootGrid);
        }

        private void BtnSleep_Click(object sender, RoutedEventArgs e)
        {
            if (_isLocked) return;
            if (_sleepTimer != null)
            {
                _sleepTimer.Stop();
                _sleepTimer = null;
                BtnSleep.Content = "Sleep";
                UpdateStatus("Sleep timer cancelled", showOsd: true);
                Keyboard.Focus(RootGrid);
                return;
            }
            _sleepTimer = new DispatcherTimer { Interval = TimeSpan.FromMinutes(30) };
            _sleepTimer.Tick += (s, args) =>
            {
                _sleepTimer.Stop();
                _sleepTimer = null;
                _mpv?.SetPaused(true);
                BtnSleep.Content = "Sleep";
                UpdateStatus("Sleep timer paused video", showOsd: true);
            };
            _sleepTimer.Start();
            BtnSleep.Content = "Sleep: 30m";
            UpdateStatus("Sleep timer set for 30 minutes", showOsd: true);
            Keyboard.Focus(RootGrid);
        }

        private void BtnLock_Click(object sender, RoutedEventArgs e)
        {
            CancelSpaceHoldIfNeeded();
            _isLocked = !_isLocked;
            BtnLock.Content = _isLocked ? "Unlock 🔒" : "Lock: OFF";
            SeekSlider.IsEnabled = !_isLocked;
            VolSlider.IsEnabled = !_isLocked;
            BrightSlider.IsEnabled = !_isLocked;
            CmbSpeed.IsEnabled = !_isLocked;
            UpdateStatus(_isLocked ? "🔒 Controls Locked (click Unlock or press L)" : "🔓 Controls Unlocked", showOsd: true);
            Keyboard.Focus(RootGrid);
        }

        private void BtnPrev_Click(object sender, RoutedEventArgs e) { if (!_isLocked && _currentIndex > 0) { SaveCurrentResume(); PlayIndex(_currentIndex - 1); } Keyboard.Focus(RootGrid); }
        private void BtnNext_Click(object sender, RoutedEventArgs e) { if (!_isLocked && _playlist.Count > 1) { SaveCurrentResume(); PlayIndex((_currentIndex + 1) % _playlist.Count); } Keyboard.Focus(RootGrid); }
        private void BtnBack10_Click(object sender, RoutedEventArgs e) { if (!_isLocked) { _mpv?.SeekRelative(-_settings.SeekSeconds); UpdateStatus($"⏪ -{_settings.SeekSeconds}s", showOsd: true); } Keyboard.Focus(RootGrid); }
        private void BtnFwd10_Click(object sender, RoutedEventArgs e) { if (!_isLocked) { _mpv?.SeekRelative(_settings.SeekSeconds); UpdateStatus($"⏩ +{_settings.SeekSeconds}s", showOsd: true); } Keyboard.Focus(RootGrid); }
        private void BtnPlayPause_Click(object sender, RoutedEventArgs e) { if (!_isLocked) { _mpv?.TogglePause(); } Keyboard.Focus(RootGrid); }

        private void BtnRepeat_Click(object sender, RoutedEventArgs e)
        {
            if (_isLocked) return;
            _repeatMode = (_repeatMode + 1) % 4;
            string[] names = { "Mode: OFF", "Loop: 1x", "Repeat: ALL", "Shuffle" };
            BtnRepeat.Content = names[_repeatMode];
            _mpv?.SetLoopSingle(_repeatMode == 1);
            UpdateStatus(names[_repeatMode], showOsd: true);
            Keyboard.Focus(RootGrid);
        }

        private void BtnAspect_Click(object sender, RoutedEventArgs e)
        {
            if (_isLocked) return;
            _aspectMode = (_aspectMode + 1) % 4;
            string[] names = { "FIT", "CROP", "FILL", "100%" };
            BtnAspect.Content = names[_aspectMode];
            _mpv?.SetAspectMode(_aspectMode);
            UpdateStatus("Aspect: " + names[_aspectMode], showOsd: true);
            Keyboard.Focus(RootGrid);
        }

        private void CmbSpeed_SelectionChanged(object sender, SelectionChangedEventArgs e)
        {
            if (_updatingSpeedCombo || _mpv == null || _isLocked) return;
            if (CmbSpeed.SelectedItem is ComboBoxItem item &&
                double.TryParse(item.Tag?.ToString(), NumberStyles.Float, CultureInfo.InvariantCulture, out double spd))
            {
                _mpv.SetSpeed(spd);
                UpdateStatus($"Speed {spd:0.##}x", showOsd: true);
            }
            Keyboard.Focus(RootGrid);
        }

        private void VolSlider_ValueChanged(object sender, RoutedPropertyChangedEventArgs<double> e)
        {
            if (_mpv == null || _isLocked) return;
            _preciseVolume = e.NewValue;
            int v = (int)Math.Round(e.NewValue);
            _mpv.SetVolume(v);
            UpdateStatus(v > 100 ? $"🔊 Volume {v}% (BOOST)" : $"🔊 Volume {v}%", showOsd: true);
        }

        private void BrightSlider_ValueChanged(object sender, RoutedPropertyChangedEventArgs<double> e)
        {
            if (_mpv == null || _isLocked) return;
            int b = (int)Math.Round(e.NewValue);
            _mpv.SetBrightness(b);
            UpdateStatus($"☀ Brightness {(b >= 0 ? "+" : "")}{b}", showOsd: true);
        }

        private void SeekSlider_MouseDown(object sender, MouseButtonEventArgs e) => _isDraggingSeek = true;

        private void SeekSlider_MouseUp(object sender, MouseButtonEventArgs e)
        {
            _isDraggingSeek = false;
            if (_mpv == null || _isLocked) return;
            double dur = _mpv.GetDouble("duration", 0.0);
            if (dur > 0.1) _mpv.SeekAbsolute((SeekSlider.Value / 1000.0) * dur);
            Keyboard.Focus(RootGrid);
        }

        private void Window_Drop(object sender, DragEventArgs e)
        {
            if (_isLocked || !e.Data.GetDataPresent(DataFormats.FileDrop)) return;
            var dropped = (string[])e.Data.GetData(DataFormats.FileDrop);
            if (dropped == null || dropped.Length == 0) return;
            string first = dropped[0];
            string ext = Path.GetExtension(first).ToLowerInvariant();
            if (SubExts.Contains(ext))
            {
                _mpv?.AddSubtitle(first);
                UpdateStatus("Loaded subtitle: " + Path.GetFileName(first), showOsd: true);
            }
            else
            {
                LoadFileWithFolderPlaylist(first);
            }
        }

        private void Window_PreviewKeyDown(object sender, KeyEventArgs e)
        {
            if (e.Key == Key.L)
            {
                e.Handled = true;
                BtnLock_Click(sender, null);
                return;
            }
            if (_isLocked || _mpv == null)
            {
                e.Handled = true;
                return;
            }

            switch (e.Key)
            {
                case Key.Space:
                    e.Handled = true;
                    if (!_spaceDown && !e.IsRepeat)
                    {
                        _spaceDown = true;
                        _spaceHeld2x = false;
                        _spaceHoldTimer.Start();
                    }
                    break;
                case Key.Right:
                    e.Handled = true;
                    _mpv.SeekRelative(_settings.SeekSeconds);
                    UpdateStatus($"⏩ +{_settings.SeekSeconds}s", showOsd: true);
                    break;
                case Key.Left:
                    e.Handled = true;
                    _mpv.SeekRelative(-_settings.SeekSeconds);
                    UpdateStatus($"⏪ -{_settings.SeekSeconds}s", showOsd: true);
                    break;
                case Key.Up:
                    e.Handled = true;
                    _preciseVolume = Math.Min(200.0, _preciseVolume + _settings.VolumeStep);
                    VolSlider.Value = _preciseVolume;
                    break;
                case Key.Down:
                    e.Handled = true;
                    _preciseVolume = Math.Max(0.0, _preciseVolume - _settings.VolumeStep);
                    VolSlider.Value = _preciseVolume;
                    break;
                case Key.C:
                    e.Handled = true;
                    CycleAudioWithFeedback();
                    break;
                case Key.V:
                    e.Handled = true;
                    CycleSubtitleWithFeedback();
                    break;
                case Key.OemOpenBrackets:
                    e.Handled = true;
                    AdjustSpeedBy(-0.25);
                    break;
                case Key.OemCloseBrackets:
                    e.Handled = true;
                    AdjustSpeedBy(0.25);
                    break;
                case Key.Back:
                    e.Handled = true;
                    _mpv.SetSpeed(1.0);
                    SelectSpeedInCombo(1.0);
                    UpdateStatus("Speed 1.0x", showOsd: true);
                    break;
                case Key.F:
                    e.Handled = true;
                    ToggleFullscreen();
                    break;
                case Key.Escape:
                    if (_isFullscreen) { e.Handled = true; ToggleFullscreen(); }
                    break;
                case Key.Z:
                    e.Handled = true;
                    _mpv.AdjustSubDelay(-0.1);
                    UpdateStatus("Sub delay -100ms", showOsd: true);
                    break;
                case Key.X:
                    e.Handled = true;
                    _mpv.AdjustSubDelay(0.1);
                    UpdateStatus("Sub delay +100ms", showOsd: true);
                    break;
                case Key.OemPlus:
                    e.Handled = true;
                    _mpv.AdjustSubScale(0.1);
                    UpdateStatus("Subtitle size +", showOsd: true);
                    break;
                case Key.OemMinus:
                    e.Handled = true;
                    _mpv.AdjustSubScale(-0.1);
                    UpdateStatus("Subtitle size -", showOsd: true);
                    break;
            }
        }

        private void Window_PreviewKeyUp(object sender, KeyEventArgs e)
        {
            if (e.Key == Key.Space)
            {
                e.Handled = true;
                _spaceHoldTimer.Stop();
                if (_spaceHeld2x)
                {
                    _spaceHeld2x = false;
                    _spaceDown = false;
                    _mpv?.SetSpeed(_speedBeforeHold);
                    UpdateStatus($"Speed {_speedBeforeHold:0.##}x", showOsd: true);
                }
                else if (_spaceDown)
                {
                    _spaceDown = false;
                    if (!_isLocked && _mpv != null)
                    {
                        _mpv.TogglePause();
                        bool paused = _mpv.GetFlag("pause", false);
                        UpdateStatus(paused ? "⏸ Paused" : "▶ Playing", showOsd: true);
                    }
                }
            }
        }

        private void Window_Deactivated(object sender, EventArgs e)
        {
            CancelSpaceHoldIfNeeded();
        }

        private void ToggleFullscreen()
        {
            if (!_isFullscreen)
            {
                _prevWindowState = WindowState;
                WindowStyle = WindowStyle.None;
                WindowState = WindowState.Maximized;
                _isFullscreen = true;
            }
            else
            {
                WindowStyle = WindowStyle.SingleBorderWindow;
                WindowState = _prevWindowState;
                _isFullscreen = false;
            }
        }

        private void Window_Closing(object sender, System.ComponentModel.CancelEventArgs e)
        {
            CancelSpaceHoldIfNeeded();
            _uiTimer.Stop();
            _sleepTimer?.Stop();
            SaveCurrentResume();
            _mpv?.Dispose();
        }

        private static string FormatSec(double sec)
        {
            if (sec <= 0 || double.IsNaN(sec) || double.IsInfinity(sec)) return "00:00";
            var ts = TimeSpan.FromSeconds(sec);
            return ts.Hours > 0 ? ts.ToString(@"h\:mm\:ss") : ts.ToString(@"mm\:ss");
        }
    }
}
