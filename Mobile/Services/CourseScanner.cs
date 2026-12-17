using System.Text.RegularExpressions;

namespace CoursePlayer.Mobile.Services;

public static partial class CourseScanner
{
    static readonly HashSet<string> VideoExt = new(StringComparer.OrdinalIgnoreCase)
        { ".mp4", ".mkv", ".webm", ".mov", ".m4v", ".3gp", ".avi", ".ts" };

    [GeneratedRegex(@"^\s*\d+\s*[-.)_]?\s*")]
    private static partial Regex LeadingNumber();

    public static string PrettyName(string name)
    {
        var n = Path.GetFileNameWithoutExtension(name).Replace('_', ' ');
        n = LeadingNumber().Replace(n, "").Trim();
        return string.IsNullOrEmpty(n) ? name : n;
    }

    public static Course Scan(string root)
    {
        var course = new Course { Root = root, Title = Path.GetFileName(root.TrimEnd('/', '\\')) };

        var top = ReadLectures(root, root);
        if (top.Count > 0)
        {
            var s = new Section { Title = "Introduction" };
            s.Lectures.AddRange(top);
            course.Sections.Add(s);
        }
        Walk(course, root, root, "");

        int i = 0;
        foreach (var l in course.AllLectures) l.Index = ++i;
        return course;
    }

    static void Walk(Course course, string root, string dir, string prefix)
    {
        IEnumerable<string> dirs;
        try { dirs = Directory.GetDirectories(dir).OrderBy(Path.GetFileName, NaturalComparer.Instance).ToList(); }
        catch { return; }

        foreach (var d in dirs)
        {
            var name = Path.GetFileName(d);
            if (name.StartsWith('.')) continue;
            var title = prefix.Length > 0 ? $"{prefix} / {PrettyName(name)}" : PrettyName(name);
            var lectures = ReadLectures(d, root);
            if (lectures.Count > 0)
            {
                var s = new Section { Title = title };
                s.Lectures.AddRange(lectures);
                course.Sections.Add(s);
            }
            Walk(course, root, d, title);
        }
    }

    static List<Lecture> ReadLectures(string dir, string root)
    {
        try
        {
            return Directory.GetFiles(dir)
                .Where(f => VideoExt.Contains(Path.GetExtension(f)) && !Path.GetFileName(f).StartsWith('.'))
                .OrderBy(Path.GetFileName, NaturalComparer.Instance)
                .Select(f => new Lecture
                {
                    Id = Path.GetRelativePath(root, f).Replace('\\', '/'),
                    Title = PrettyName(Path.GetFileName(f)),
                    FilePath = f,
                })
                .ToList();
        }
        catch { return new(); }
    }

    public static int CountLectures(string root)
    {
        try
        {
            return Directory.EnumerateFiles(root, "*", SearchOption.AllDirectories)
                .Count(f => VideoExt.Contains(Path.GetExtension(f)) && !Path.GetFileName(f).StartsWith('.'));
        }
        catch { return 0; }
    }
}

/// <summary>Sorts "2 Intro" before "10 Outro".</summary>
public sealed partial class NaturalComparer : IComparer<string?>
{
    public static readonly NaturalComparer Instance = new();

    [GeneratedRegex(@"(\d+)")]
    private static partial Regex Digits();

    public int Compare(string? a, string? b)
    {
        if (a == null || b == null) return string.Compare(a, b, StringComparison.OrdinalIgnoreCase);
        var pa = Digits().Split(a);
        var pb = Digits().Split(b);
        for (int i = 0; i < Math.Min(pa.Length, pb.Length); i++)
        {
            int c;
            if (i % 2 == 1 && long.TryParse(pa[i], out var na) && long.TryParse(pb[i], out var nb))
                c = na.CompareTo(nb);
            else
                c = string.Compare(pa[i], pb[i], StringComparison.OrdinalIgnoreCase);
            if (c != 0) return c;
        }
        return pa.Length.CompareTo(pb.Length);
    }
}
