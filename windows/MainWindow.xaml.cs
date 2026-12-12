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
        private static readonly string[] VideoExts = { ".webm", ".mp4", ".mkv", ".avi", ".mov", ".flv", ".wmv", ".m4v", ".ts", ".3gp" };
        private static readonly string[] SubExts = { ".srt", ".ass", ".ssa", ".vtt", ".sub" };

        private MpvPlayer _mpv;
        private readonly DispatcherTimer _uiTimer;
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
        private bool _holding2x;
        private double _speedBeforeHold = 1.0;

        public MainWindow(string initialFile = null)
        {
            InitializeComponent();
            _uiTimer = new DispatcherTimer { Interval = TimeSpan.FromMilliseconds(350) };
            _uiTimer.Tick += UiTimer_Tick;

            Loaded += (s, e) =>
            {
                try
                {
                    _mpv = new MpvPlayer(MpvPanel.Handle);
                    MpvPanel.MouseDoubleClick += MpvPanel_MouseDoubleClick;
                    MpvPanel.MouseWheel += MpvPanel_MouseWheel;
                    _uiTimer.Start();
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

        private void MpvPanel_MouseDoubleClick(object sender, System.Windows.Forms.MouseEventArgs e)
        {
            if (_isLocked || _mpv == null) return;
            int third = Math.Max(1, MpvPanel.Width / 3);
            if (e.X < third)
            {
                _mpv.SeekRelative(-10);
                TxtStatus.Text = "Seek -10s";
            }
            else if (e.X > third * 2)
            {
                _mpv.SeekRelative(10);
                TxtStatus.Text = "Seek +10s";
            }
            else
            {
                ToggleFullscreen();
            }
        }

        private void MpvPanel_MouseWheel(object sender, System.Windows.Forms.MouseEventArgs e)
        {
            if (_isLocked || _mpv == null) return;
            double next = Math.Max(0, Math.Min(200, VolSlider.Value + (e.Delta > 0 ? 10 : -10)));
            VolSlider.Value = next;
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

            bool eof = _mpv.GetFlag("eof-reached", false);
            if (eof && !_eofHandled)
            {
                _eofHandled = true;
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
            double resume = ResumeStore.GetPosition(path);
            _mpv.LoadFile(path, resume);
            Title = "SC Video Player — " + Path.GetFileName(path);
            TxtStatus.Text = resume > 2.0 ? $"Resumed {Path.GetFileName(path)} at {FormatSec(resume)}" : Path.GetFileName(path);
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
            if (_mpv == null || _currentIndex < 0 || _currentIndex >= _playlist.Count) return;
            ResumeStore.SavePosition(_playlist[_currentIndex], _mpv.GetDouble("time-pos", 0), _mpv.GetDouble("duration", 0));
        }

        private void BtnOpen_Click(object sender, RoutedEventArgs e)
        {
            if (_isLocked) return;
            var dlg = new OpenFileDialog
            {
                Title = "Open Video",
                Filter = "Video Files|*.webm;*.mp4;*.mkv;*.avi;*.mov;*.flv;*.wmv;*.m4v;*.ts|All Files|*.*"
            };
            if (dlg.ShowDialog() == true) LoadFileWithFolderPlaylist(dlg.FileName);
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
                TxtStatus.Text = "Subtitle: " + Path.GetFileName(dlg.FileName);
            }
        }

        private void BtnSubCycle_Click(object sender, RoutedEventArgs e) { if (!_isLocked) { _mpv?.CycleSubtitle(); TxtStatus.Text = "Cycled subtitle"; } }
        private void BtnAudioCycle_Click(object sender, RoutedEventArgs e) { if (!_isLocked) { _mpv?.CycleAudio(); TxtStatus.Text = "Cycled audio track"; } }
        private void BtnAbLoop_Click(object sender, RoutedEventArgs e) { if (!_isLocked) { _mpv?.ToggleAbLoop(); TxtStatus.Text = "Toggled A-B Loop"; } }

        private void BtnScreenshot_Click(object sender, RoutedEventArgs e)
        {
            if (_isLocked || _mpv == null) return;
            string picDir = Environment.GetFolderPath(Environment.SpecialFolder.MyPictures);
            string outFile = Path.Combine(picDir, $"SC_Shot_{DateTime.Now:yyyyMMdd_HHmmss}.png");
            _mpv.Screenshot(outFile);
            TxtStatus.Text = "Saved screenshot: " + Path.GetFileName(outFile);
        }

        private void BtnPinTop_Click(object sender, RoutedEventArgs e)
        {
            if (_isLocked) return;
            Topmost = !Topmost;
            BtnPinTop.Content = Topmost ? "PiP: ON" : "PiP / Top";
        }

        private void BtnSleep_Click(object sender, RoutedEventArgs e)
        {
            if (_isLocked) return;
            if (_sleepTimer != null)
            {
                _sleepTimer.Stop();
                _sleepTimer = null;
                BtnSleep.Content = "Sleep";
                TxtStatus.Text = "Sleep timer cancelled";
                return;
            }
            _sleepTimer = new DispatcherTimer { Interval = TimeSpan.FromMinutes(30) };
            _sleepTimer.Tick += (s, args) =>
            {
                _sleepTimer.Stop();
                _sleepTimer = null;
                _mpv?.SetPaused(true);
                BtnSleep.Content = "Sleep";
                TxtStatus.Text = "Sleep timer paused video";
            };
            _sleepTimer.Start();
            BtnSleep.Content = "Sleep: 30m";
            TxtStatus.Text = "Sleep timer set for 30 minutes (click again to cancel)";
        }

        private void BtnLock_Click(object sender, RoutedEventArgs e)
        {
            _isLocked = !_isLocked;
            BtnLock.Content = _isLocked ? "Unlock 🔒" : "Lock: OFF";
            SeekSlider.IsEnabled = !_isLocked;
            VolSlider.IsEnabled = !_isLocked;
            BrightSlider.IsEnabled = !_isLocked;
            CmbSpeed.IsEnabled = !_isLocked;
            TxtStatus.Text = _isLocked ? "Controls Locked (click Unlock or press L)" : "Controls Unlocked";
        }

        private void BtnPrev_Click(object sender, RoutedEventArgs e) { if (!_isLocked && _currentIndex > 0) { SaveCurrentResume(); PlayIndex(_currentIndex - 1); } }
        private void BtnNext_Click(object sender, RoutedEventArgs e) { if (!_isLocked && _playlist.Count > 1) { SaveCurrentResume(); PlayIndex((_currentIndex + 1) % _playlist.Count); } }
        private void BtnBack10_Click(object sender, RoutedEventArgs e) { if (!_isLocked) _mpv?.SeekRelative(-10); }
        private void BtnFwd10_Click(object sender, RoutedEventArgs e) { if (!_isLocked) _mpv?.SeekRelative(10); }
        private void BtnPlayPause_Click(object sender, RoutedEventArgs e) { if (!_isLocked) _mpv?.TogglePause(); }

        private void BtnRepeat_Click(object sender, RoutedEventArgs e)
        {
            if (_isLocked) return;
            _repeatMode = (_repeatMode + 1) % 4;
            string[] names = { "Mode: OFF", "Loop: 1x", "Repeat: ALL", "Shuffle" };
            BtnRepeat.Content = names[_repeatMode];
            _mpv?.SetLoopSingle(_repeatMode == 1);
        }

        private void BtnAspect_Click(object sender, RoutedEventArgs e)
        {
            if (_isLocked) return;
            _aspectMode = (_aspectMode + 1) % 4;
            string[] names = { "FIT", "CROP", "FILL", "100%" };
            BtnAspect.Content = names[_aspectMode];
            _mpv?.SetAspectMode(_aspectMode);
        }

        private void CmbSpeed_SelectionChanged(object sender, SelectionChangedEventArgs e)
        {
            if (_mpv == null || _isLocked) return;
            if (CmbSpeed.SelectedItem is ComboBoxItem item &&
                double.TryParse(item.Tag?.ToString(), NumberStyles.Float, CultureInfo.InvariantCulture, out double spd))
            {
                _mpv.SetSpeed(spd);
            }
        }

        private void VolSlider_ValueChanged(object sender, RoutedPropertyChangedEventArgs<double> e)
        {
            if (_mpv == null || _isLocked) return;
            int v = (int)Math.Round(e.NewValue);
            _mpv.SetVolume(v);
            TxtStatus.Text = v > 100 ? $"Volume {v}% (BOOST)" : $"Volume {v}%";
        }

        private void BrightSlider_ValueChanged(object sender, RoutedPropertyChangedEventArgs<double> e)
        {
            if (_mpv == null || _isLocked) return;
            int b = (int)Math.Round(e.NewValue);
            _mpv.SetBrightness(b);
            TxtStatus.Text = $"Brightness {(b >= 0 ? "+" : "")}{b}";
        }

        private void SeekSlider_MouseDown(object sender, MouseButtonEventArgs e) => _isDraggingSeek = true;

        private void SeekSlider_MouseUp(object sender, MouseButtonEventArgs e)
        {
            _isDraggingSeek = false;
            if (_mpv == null || _isLocked) return;
            double dur = _mpv.GetDouble("duration", 0.0);
            if (dur > 0.1) _mpv.SeekAbsolute((SeekSlider.Value / 1000.0) * dur);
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
                TxtStatus.Text = "Loaded subtitle: " + Path.GetFileName(first);
            }
            else
            {
                LoadFileWithFolderPlaylist(first);
            }
        }

        private void Window_KeyDown(object sender, KeyEventArgs e)
        {
            if (e.Key == Key.L)
            {
                BtnLock_Click(sender, null);
                return;
            }
            if (_isLocked || _mpv == null) return;

            switch (e.Key)
            {
                case Key.Space: _mpv.TogglePause(); break;
                case Key.Right: _mpv.SeekRelative(10); break;
                case Key.Left: _mpv.SeekRelative(-10); break;
                case Key.Up: VolSlider.Value = Math.Min(200, VolSlider.Value + 10); break;
                case Key.Down: VolSlider.Value = Math.Max(0, VolSlider.Value - 10); break;
                case Key.F: ToggleFullscreen(); break;
                case Key.Escape: if (_isFullscreen) ToggleFullscreen(); break;
                case Key.V: _mpv.CycleSubtitle(); break;
                case Key.Z: _mpv.AdjustSubDelay(-0.1); TxtStatus.Text = "Sub delay -100ms"; break;
                case Key.X: _mpv.AdjustSubDelay(0.1); TxtStatus.Text = "Sub delay +100ms"; break;
                case Key.OemPlus: _mpv.AdjustSubScale(0.1); break;
                case Key.OemMinus: _mpv.AdjustSubScale(-0.1); break;
                case Key.S:
                    if (!_holding2x && !e.IsRepeat)
                    {
                        _holding2x = true;
                        _speedBeforeHold = _mpv.GetDouble("speed", 1.0);
                        _mpv.SetSpeed(2.0);
                        TxtStatus.Text = "⏩ Holding 2.0x Speed";
                    }
                    break;
            }
        }

        private void Window_KeyUp(object sender, KeyEventArgs e)
        {
            if (e.Key == Key.S && _holding2x)
            {
                _holding2x = false;
                _mpv?.SetSpeed(_speedBeforeHold);
                TxtStatus.Text = $"Speed {_speedBeforeHold:0.##}x";
            }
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
