using System.Windows;

namespace SCVideoPlayer
{
    public partial class App : Application
    {
        private void Application_Startup(object sender, StartupEventArgs e)
        {
            string initialFile = e.Args.Length > 0 ? e.Args[0] : null;
            var window = new MainWindow(initialFile);
            window.Show();
        }
    }
}
