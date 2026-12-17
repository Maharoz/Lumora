using System.ComponentModel;
using System.Runtime.CompilerServices;

namespace CoursePlayer.Mobile.Services;

public class Lecture
{
    public required string Id { get; init; }        // path relative to course root
    public required string Title { get; init; }
    public required string FilePath { get; init; }
    public int Index { get; set; }
}

public class Section
{
    public required string Title { get; init; }
    public List<Lecture> Lectures { get; } = new();
}

public class Course
{
    public required string Root { get; init; }
    public required string Title { get; init; }
    public List<Section> Sections { get; } = new();
    public IEnumerable<Lecture> AllLectures => Sections.SelectMany(s => s.Lectures);
}

public class CourseState
{
    public Dictionary<string, bool> Completed { get; set; } = new();
    public Dictionary<string, double> Positions { get; set; } = new();
    public Dictionary<string, double> Durations { get; set; } = new();
    public string? Last { get; set; }
}

public class AppData
{
    public List<string> Recent { get; set; } = new();
    public Dictionary<string, CourseState> Courses { get; set; } = new();
}

public abstract class Observable : INotifyPropertyChanged
{
    public event PropertyChangedEventHandler? PropertyChanged;
    protected void Set<T>(ref T field, T value, [CallerMemberName] string? name = null)
    {
        if (EqualityComparer<T>.Default.Equals(field, value)) return;
        field = value;
        PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(name));
    }
    protected void Raise(string name) => PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(name));
}

/// <summary>Row shown in the "Lectures" list.</summary>
public class LectureItem : Observable
{
    public LectureItem(Lecture lecture) => Lecture = lecture;
    public Lecture Lecture { get; }
    public string Number => Lecture.Index.ToString();
    public string Title => Lecture.Title;

    bool _completed;
    public bool IsCompleted
    {
        get => _completed;
        set { Set(ref _completed, value); Raise(nameof(CheckText)); Raise(nameof(CheckColor)); }
    }
    public string CheckText => IsCompleted ? "✔" : "○";
    public Color CheckColor => IsCompleted ? Color.FromArgb("#A435F0") : Color.FromArgb("#6A6F73");

    bool _active;
    public bool IsActive { get => _active; set { Set(ref _active, value); Raise(nameof(RowColor)); } }
    public Color RowColor => IsActive ? Color.FromArgb("#E9E3FB") : Colors.White;

    string _duration = "Video";
    public string DurationText { get => _duration; set => Set(ref _duration, value); }
}

/// <summary>Collapsible section group for the grouped CollectionView.</summary>
public class SectionGroup : List<LectureItem>, INotifyPropertyChanged, System.Collections.Specialized.INotifyCollectionChanged
{
    public SectionGroup(int number, Section section, IEnumerable<LectureItem> items)
    {
        Number = number;
        Section = section;
        All = items.ToList();
    }

    public int Number { get; }
    public Section Section { get; }
    public List<LectureItem> All { get; }
    public string Header => $"Section {Number} - {Section.Title}";

    string _meta = "";
    public string Meta { get => _meta; set { _meta = value; PropertyChanged?.Invoke(this, new(nameof(Meta))); } }

    bool _expanded;
    public bool IsExpanded
    {
        get => _expanded;
        set
        {
            if (_expanded == value) return;
            _expanded = value;
            Clear();
            if (value) AddRange(All);
            CollectionChanged?.Invoke(this, new(System.Collections.Specialized.NotifyCollectionChangedAction.Reset));
            PropertyChanged?.Invoke(this, new(nameof(IsExpanded)));
            PropertyChanged?.Invoke(this, new(nameof(Chevron)));
        }
    }
    public string Chevron => IsExpanded ? "▲" : "▼";

    public event PropertyChangedEventHandler? PropertyChanged;
    public event System.Collections.Specialized.NotifyCollectionChangedEventHandler? CollectionChanged;
}

public class CourseCard
{
    public required string Root { get; init; }
    public required string Title { get; init; }
    public int Total { get; init; }
    public int Done { get; init; }
    public double Progress => Total == 0 ? 0 : (double)Done / Total;
    public string Initial => string.IsNullOrWhiteSpace(Title) ? "?" : Title.Trim()[..1].ToUpperInvariant();
    public string Meta => Done == 0 ? $"START COURSE · {Total} lectures" : $"{(int)Math.Round(Progress * 100)}% complete · {Total} lectures";
}
