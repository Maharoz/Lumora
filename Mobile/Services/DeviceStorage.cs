namespace CoursePlayer.Mobile.Services;

/// <summary>Android storage permission + video duration probing.</summary>
public static class DeviceStorage
{
    /// <summary>Makes sure the app may read video files anywhere on the phone.</summary>
    public static async Task<bool> EnsureAccessAsync(Page page)
    {
#if ANDROID
        if (OperatingSystem.IsAndroidVersionAtLeast(30))
        {
            if (Android.OS.Environment.IsExternalStorageManager) return true;

            bool go = await page.DisplayAlertAsync("Allow file access",
                "Lumora needs \"All files access\" to play your downloaded course videos.\n\nOn the next screen, turn on \"Allow access to manage all files\", then come back.",
                "Open settings", "Cancel");
            if (!go) return false;

            var ctx = Platform.CurrentActivity ?? Android.App.Application.Context;
            var intent = new Android.Content.Intent(
                Android.Provider.Settings.ActionManageAppAllFilesAccessPermission,
                Android.Net.Uri.Parse("package:" + ctx.PackageName));
            intent.AddFlags(Android.Content.ActivityFlags.NewTask);
            ctx.StartActivity(intent);

            // Wait until the user returns from Settings.
            for (int i = 0; i < 120 && !Android.OS.Environment.IsExternalStorageManager; i++)
                await Task.Delay(1000);
            return Android.OS.Environment.IsExternalStorageManager;
        }

        var status = await Permissions.CheckStatusAsync<Permissions.StorageRead>();
        if (status != PermissionStatus.Granted)
            status = await Permissions.RequestAsync<Permissions.StorageRead>();
        return status == PermissionStatus.Granted;
#else
        await Task.CompletedTask;
        return true;
#endif
    }

    public static bool HasAccess()
    {
#if ANDROID
        if (OperatingSystem.IsAndroidVersionAtLeast(30)) return Android.OS.Environment.IsExternalStorageManager;
#endif
        return true;
    }

    /// <summary>Returns the video length in seconds (0 if unknown).</summary>
    public static double GetDurationSeconds(string file)
    {
#if ANDROID
        try
        {
            using var r = new Android.Media.MediaMetadataRetriever();
            r.SetDataSource(file);
            var ms = r.ExtractMetadata(Android.Media.MetadataKey.Duration);
            return long.TryParse(ms, out var v) ? v / 1000.0 : 0;
        }
        catch { return 0; }
#else
        return 0;
#endif
    }

    public static string FormatMinutes(double sec)
    {
        if (sec <= 0) return "Video";
        var t = TimeSpan.FromSeconds(sec);
        return t.TotalHours >= 1
            ? $"Video · {(int)t.TotalHours}:{t.Minutes:00}:{t.Seconds:00}"
            : $"Video · {t.Minutes:00}:{t.Seconds:00} mins";
    }

    public static string FormatTotal(double sec)
    {
        var m = (int)Math.Round(sec / 60);
        return m >= 60 ? $"{m / 60}hr {m % 60}min" : $"{m}min";
    }
}
