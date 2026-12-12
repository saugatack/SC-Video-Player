using System;
using System.Globalization;
using System.Runtime.InteropServices;
using System.Text;

namespace SCVideoPlayer
{
    public sealed class MpvPlayer : IDisposable
    {
        private const string DllName = "libmpv-2.dll";
        private IntPtr _handle;

        [DllImport(DllName, CallingConvention = CallingConvention.Cdecl)]
        private static extern IntPtr mpv_create();

        [DllImport(DllName, CallingConvention = CallingConvention.Cdecl)]
        private static extern int mpv_initialize(IntPtr ctx);

        [DllImport(DllName, CallingConvention = CallingConvention.Cdecl)]
        private static extern void mpv_terminate_destroy(IntPtr ctx);

        [DllImport(DllName, CallingConvention = CallingConvention.Cdecl)]
        private static extern int mpv_set_option(IntPtr ctx, byte[] name, int format, ref long data);

        [DllImport(DllName, CallingConvention = CallingConvention.Cdecl)]
        private static extern int mpv_set_option_string(IntPtr ctx, byte[] name, byte[] data);

        [DllImport(DllName, CallingConvention = CallingConvention.Cdecl)]
        private static extern int mpv_command(IntPtr ctx, IntPtr[] args);

        [DllImport(DllName, CallingConvention = CallingConvention.Cdecl)]
        private static extern int mpv_set_property_string(IntPtr ctx, byte[] name, byte[] data);

        [DllImport(DllName, CallingConvention = CallingConvention.Cdecl)]
        private static extern int mpv_get_property(IntPtr ctx, byte[] name, int format, out double data);

        [DllImport(DllName, CallingConvention = CallingConvention.Cdecl)]
        private static extern int mpv_get_property(IntPtr ctx, byte[] name, int format, out int data);

        private const int MPV_FORMAT_FLAG = 3;
        private const int MPV_FORMAT_INT64 = 4;
        private const int MPV_FORMAT_DOUBLE = 5;

        public MpvPlayer(IntPtr hostHwnd)
        {
            _handle = mpv_create();
            if (_handle == IntPtr.Zero)
                throw new InvalidOperationException("Failed to create libmpv instance. Ensure libmpv-2.dll is next to SCVideoPlayer.exe.");

            long wid = hostHwnd.ToInt64();
            mpv_set_option(_handle, Utf8("wid"), MPV_FORMAT_INT64, ref wid);

            // Windows 7 / 8 / 10 / 11 safe renderer + exact seeking on broken .webm files
            SetOption("vo", "gpu,direct3d");
            SetOption("hwdec", "auto-safe");
            SetOption("hr-seek", "yes");
            SetOption("hr-seek-framedrop", "no");
            SetOption("index", "default");
            SetOption("demuxer-mkv-probe-start-time", "no");
            SetOption("volume-max", "200");
            SetOption("keep-open", "yes");
            SetOption("sub-auto", "fuzzy");

            if (mpv_initialize(_handle) < 0)
                throw new InvalidOperationException("mpv_initialize failed.");
        }

        private static byte[] Utf8(string s) => Encoding.UTF8.GetBytes(s + "\0");
        private static string Fmt(double v) => v.ToString("0.###", CultureInfo.InvariantCulture);

        public void SetOption(string name, string value)
        {
            if (_handle != IntPtr.Zero) mpv_set_option_string(_handle, Utf8(name), Utf8(value));
        }

        public void SetProperty(string name, string value)
        {
            if (_handle != IntPtr.Zero) mpv_set_property_string(_handle, Utf8(name), Utf8(value));
        }

        public double GetDouble(string name, double fallback = 0.0)
        {
            if (_handle == IntPtr.Zero) return fallback;
            return mpv_get_property(_handle, Utf8(name), MPV_FORMAT_DOUBLE, out double val) >= 0 ? val : fallback;
        }

        public bool GetFlag(string name, bool fallback = false)
        {
            if (_handle == IntPtr.Zero) return fallback;
            return mpv_get_property(_handle, Utf8(name), MPV_FORMAT_FLAG, out int val) >= 0 ? (val != 0) : fallback;
        }

        public void Command(params string[] args)
        {
            if (_handle == IntPtr.Zero) return;
            var ptrs = new IntPtr[args.Length + 1];
            try
            {
                for (int i = 0; i < args.Length; i++)
                {
                    byte[] bytes = Utf8(args[i]);
                    ptrs[i] = Marshal.AllocHGlobal(bytes.Length);
                    Marshal.Copy(bytes, 0, ptrs[i], bytes.Length);
                }
                ptrs[args.Length] = IntPtr.Zero;
                mpv_command(_handle, ptrs);
            }
            finally
            {
                for (int i = 0; i < args.Length; i++)
                {
                    if (ptrs[i] != IntPtr.Zero) Marshal.FreeHGlobal(ptrs[i]);
                }
            }
        }

        public void LoadFile(string path, double resumeSeconds = 0.0)
        {
            Command("loadfile", path);
            if (resumeSeconds > 2.0) SetProperty("time-pos", Fmt(resumeSeconds));
        }

        public void SeekRelative(double seconds) => Command("seek", Fmt(seconds), "relative+exact");
        public void SeekAbsolute(double seconds) => Command("seek", Fmt(Math.Max(0.0, seconds)), "absolute+exact");
        public void TogglePause() => Command("cycle", "pause");
        public void SetPaused(bool paused) => SetProperty("pause", paused ? "yes" : "no");
        public void SetSpeed(double speed) => SetProperty("speed", Fmt(Math.Max(0.25, Math.Min(4.0, speed))));
        public void SetVolume(int percent) => SetProperty("volume", Math.Max(0, Math.Min(200, percent)).ToString(CultureInfo.InvariantCulture));
        public void SetBrightness(int value) => SetProperty("brightness", Math.Max(-50, Math.Min(50, value)).ToString(CultureInfo.InvariantCulture));
        public void AddSubtitle(string file) => Command("sub-add", file, "select");
        public void CycleSubtitle() => Command("cycle", "sub");
        public void CycleAudio() => Command("cycle", "audio");
        public void AdjustSubDelay(double deltaSec) => Command("add", "sub-delay", Fmt(deltaSec));
        public void AdjustSubScale(double delta) => Command("add", "sub-scale", Fmt(delta));
        public void ToggleAbLoop() => Command("ab-loop");
        public void SetLoopSingle(bool on) => SetProperty("loop-file", on ? "inf" : "no");
        public void Screenshot(string outPath) => Command("screenshot-to-file", outPath, "subtitles");

        public void SetAspectMode(int mode)
        {
            switch (mode)
            {
                case 0: // Fit
                    SetProperty("keepaspect", "yes");
                    SetProperty("panscan", "0");
                    SetProperty("video-zoom", "0");
                    break;
                case 1: // Crop
                    SetProperty("keepaspect", "yes");
                    SetProperty("panscan", "1");
                    SetProperty("video-zoom", "0");
                    break;
                case 2: // Stretch
                    SetProperty("keepaspect", "no");
                    SetProperty("panscan", "0");
                    SetProperty("video-zoom", "0");
                    break;
                default: // 100%
                    SetProperty("keepaspect", "yes");
                    SetProperty("panscan", "0");
                    SetProperty("video-zoom", "0");
                    break;
            }
        }

        public void Dispose()
        {
            if (_handle != IntPtr.Zero)
            {
                mpv_terminate_destroy(_handle);
                _handle = IntPtr.Zero;
            }
        }
    }
}
