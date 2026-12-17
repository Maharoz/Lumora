using System.Text.Json;

namespace CoursePlayer.Mobile.Services;

/// <summary>Saves library + progress as JSON in the app's private storage.</summary>
public static class DataStore
{
    static readonly string FilePath = Path.Combine(FileSystem.AppDataDirectory, "courseplayer-data.json");
    static readonly object Gate = new();
    static AppData? _data;

    public static AppData Data
    {
        get
        {
            lock (Gate)
            {
                if (_data != null) return _data;
                try { _data = JsonSerializer.Deserialize<AppData>(File.ReadAllText(FilePath)); } catch { }
                return _data ??= new AppData();
            }
        }
    }

    public static CourseState StateFor(string root)
    {
        lock (Gate)
        {
            if (!Data.Courses.TryGetValue(root, out var s))
                Data.Courses[root] = s = new CourseState();
            return s;
        }
    }

    public static void AddRecent(string root)
    {
        lock (Gate)
        {
            Data.Recent.Remove(root);
            Data.Recent.Insert(0, root);
        }
        Save();
    }

    public static void Remove(string root)
    {
        lock (Gate) Data.Recent.Remove(root);
        Save();
    }

    public static void Save()
    {
        lock (Gate)
        {
            try { File.WriteAllText(FilePath, JsonSerializer.Serialize(Data)); } catch { }
        }
    }
}
