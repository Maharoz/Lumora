using CommunityToolkit.Maui.Core;
using CommunityToolkit.Maui.Views;
using CoursePlayer.Mobile.Services;

namespace CoursePlayer.Mobile.Pages;

/// <summary>Udemy-style course screen: video on top, lecture list below.</summary>
public class CoursePage : ContentPage
{
    static readonly double[] Speeds = { 0.5, 0.75, 1, 1.25, 1.5, 1.75, 2 };

    readonly Course _course;
    readonly CourseState _state;
    readonly List<LectureItem> _items;
    readonly List<SectionGroup> _groups;

    readonly MediaElement _player;
    readonly Grid _videoBox;
    readonly Grid _root;
    readonly View _infoPanel;
    readonly CollectionView _list;
    readonly Label _lectureTitle, _progressText, _speedLabel;
    readonly ProgressBar _progressBar;
    readonly Grid _upNext;
    readonly Label _upNextTitle, _countdown;

    LectureItem? _current;
    bool _autoplayOnOpen;
    DateTime _lastSave = DateTime.MinValue;
    IDispatcherTimer? _nextTimer;
    readonly CancellationTokenSource _cts = new();

    public CoursePage(Course course)
    {
        _course = course;
        _state = DataStore.StateFor(course.Root);
        Title = course.Title;
        BackgroundColor = Colors.White;
        Shell.SetBackgroundColor(this, Theme.Header);
        Shell.SetForegroundColor(this, Colors.White);
        Shell.SetTitleColor(this, Colors.White);

        _items = course.AllLectures.Select(l => new LectureItem(l)
        {
            IsCompleted = _state.Completed.ContainsKey(l.Id),
            DurationText = DeviceStorage.FormatMinutes(_state.Durations.GetValueOrDefault(l.Id)),
        }).ToList();
        var byId = _items.ToDictionary(i => i.Lecture.Id);
        _groups = course.Sections.Select((s, i) => new SectionGroup(i + 1, s, s.Lectures.Select(l => byId[l.Id]))).ToList();

        // ---------- video ----------
        _player = new MediaElement
        {
            ShouldShowPlaybackControls = true,
            ShouldAutoPlay = false,
            ShouldKeepScreenOn = true,
            Aspect = Aspect.AspectFit,
            BackgroundColor = Colors.Black,
            Speed = Preferences.Get("speed", 1.0),
        };
        _player.MediaOpened += OnMediaOpened;
        _player.MediaEnded += OnMediaEnded;
        _player.PositionChanged += OnPositionChanged;
        _player.MediaFailed += (_, e) => MainThread.BeginInvokeOnMainThread(async () =>
            await DisplayAlertAsync("Cannot play video", e.ErrorMessage, "OK"));

        _upNextTitle = new Label { TextColor = Colors.White, FontSize = 18, FontAttributes = FontAttributes.Bold, HorizontalTextAlignment = TextAlignment.Center, Margin = new Thickness(24, 0) };
        _countdown = new Label { TextColor = Colors.White, FontSize = 22, HorizontalOptions = LayoutOptions.Center, VerticalOptions = LayoutOptions.Center };
        var cancelBtn = new Button { Text = "Cancel", BackgroundColor = Colors.Transparent, TextColor = Colors.White, BorderColor = Colors.White, BorderWidth = 1, CornerRadius = 4 };
        var playNowBtn = new Button { Text = "Play now", BackgroundColor = Theme.Purple, TextColor = Colors.White, CornerRadius = 4, FontAttributes = FontAttributes.Bold };
        cancelBtn.Clicked += (_, _) => HideUpNext();
        playNowBtn.Clicked += (_, _) => { HideUpNext(); PlayNeighbour(+1); };
        _upNext = new Grid
        {
            BackgroundColor = Color.FromRgba(0, 0, 0, 0.85),
            IsVisible = false,
            Children =
            {
                new VerticalStackLayout
                {
                    Spacing = 10, VerticalOptions = LayoutOptions.Center,
                    Children =
                    {
                        new Label { Text = "Up next", TextColor = Theme.Border, HorizontalOptions = LayoutOptions.Center },
                        _upNextTitle,
                        new Border { Stroke = Theme.Purple, StrokeThickness = 3, WidthRequest = 56, HeightRequest = 56,
                                     StrokeShape = new Microsoft.Maui.Controls.Shapes.Ellipse(), Content = _countdown },
                        new HorizontalStackLayout { Spacing = 12, HorizontalOptions = LayoutOptions.Center, Children = { cancelBtn, playNowBtn } },
                    }
                }
            }
        };

        _videoBox = new Grid { BackgroundColor = Colors.Black, Children = { _player, _upNext } };

        // ---------- info panel (title, controls, progress) ----------
        _lectureTitle = new Label { FontSize = 17, FontAttributes = FontAttributes.Bold, TextColor = Theme.Text, MaxLines = 2, LineBreakMode = LineBreakMode.TailTruncation };
        _progressText = new Label { FontSize = 12, TextColor = Theme.Muted };
        _progressBar = new ProgressBar { ProgressColor = Theme.Purple, HeightRequest = 4 };
        _speedLabel = new Label();

        var prev = ControlButton("⏮  Prev");
        var speed = ControlButton(SpeedText(_player.Speed));
        var next = ControlButton("Next  ⏭");
        prev.Clicked += (_, _) => PlayNeighbour(-1);
        next.Clicked += (_, _) => PlayNeighbour(+1);
        speed.Clicked += async (_, _) =>
        {
            var pick = await DisplayActionSheetAsync("Playback speed", "Cancel", null, Speeds.Select(SpeedText).ToArray());
            var s = Speeds.FirstOrDefault(x => SpeedText(x) == pick);
            if (s > 0)
            {
                _player.Speed = s;
                Preferences.Set("speed", s);
                speed.Text = SpeedText(s);
            }
        };

        var controls = new Grid
        {
            ColumnDefinitions = { new(GridLength.Star), new(GridLength.Star), new(GridLength.Star) },
            ColumnSpacing = 8,
        };
        controls.Add(prev, 0, 0);
        controls.Add(speed, 1, 0);
        controls.Add(next, 2, 0);

        _infoPanel = new VerticalStackLayout
        {
            Padding = new Thickness(16, 12, 16, 8),
            Spacing = 8,
            Children =
            {
                _lectureTitle,
                controls,
                _progressBar,
                _progressText,
                new Label { Text = "Lectures", FontSize = 16, FontAttributes = FontAttributes.Bold, TextColor = Theme.Text, Margin = new Thickness(0, 8, 0, 0) },
                new BoxView { HeightRequest = 2, Color = Theme.Text, WidthRequest = 70, HorizontalOptions = LayoutOptions.Start },
            }
        };

        // ---------- lecture list ----------
        _list = new CollectionView
        {
            IsGrouped = true,
            SelectionMode = SelectionMode.None,
            GroupHeaderTemplate = new DataTemplate(BuildGroupHeader),
            ItemTemplate = new DataTemplate(BuildLectureRow),
            ItemsSource = _groups,
        };

        _root = new Grid
        {
            RowDefinitions = { new(GridLength.Auto), new(GridLength.Auto), new(GridLength.Star) },
        };
        _root.Add(_videoBox, 0, 0);
        _root.Add(_infoPanel, 0, 1);
        _root.Add(_list, 0, 2);
        Content = _root;

        SizeChanged += (_, _) => Relayout();
#if ANDROID
        _player.HandlerChanged += (_, _) => HookFullscreenButton();
        _player.Loaded += (_, _) => HookFullscreenButton();
#endif

        UpdateProgress();
        foreach (var g in _groups) UpdateGroupMeta(g);

        var start = _items.FirstOrDefault(i => i.Lecture.Id == _state.Last)
                    ?? _items.FirstOrDefault(i => !i.IsCompleted)
                    ?? _items[0];
        Load(start, autoplay: false);

        _ = ProbeDurationsAsync(_cts.Token);
    }

    static string SpeedText(double s) => $"{s:0.##}x";

    static Button ControlButton(string text) => new()
    {
        Text = text,
        BackgroundColor = Theme.SectionBg,
        TextColor = Theme.Text,
        BorderColor = Theme.Border,
        BorderWidth = 1,
        CornerRadius = 4,
        FontSize = 14,
        FontAttributes = FontAttributes.Bold,
        Padding = new Thickness(4, 6),
    };

    // ---------- templates ----------
    View BuildGroupHeader()
    {
        var header = new Label { FontAttributes = FontAttributes.Bold, FontSize = 15, TextColor = Theme.Text };
        header.SetBinding(Label.TextProperty, nameof(SectionGroup.Header));
        var meta = new Label { FontSize = 12, TextColor = Theme.Muted };
        meta.SetBinding(Label.TextProperty, nameof(SectionGroup.Meta));
        var chev = new Label { FontSize = 12, TextColor = Theme.Text, VerticalOptions = LayoutOptions.Center };
        chev.SetBinding(Label.TextProperty, nameof(SectionGroup.Chevron));

        var g = new Grid
        {
            BackgroundColor = Theme.SectionBg,
            Padding = new Thickness(16, 14),
            ColumnDefinitions = { new(GridLength.Star), new(GridLength.Auto) },
        };
        g.Add(new VerticalStackLayout { Spacing = 4, Children = { header, meta } }, 0, 0);
        g.Add(chev, 1, 0);

        var tap = new TapGestureRecognizer();
        tap.Tapped += (s, _) =>
        {
            if (((BindableObject)s!).BindingContext is SectionGroup sg) sg.IsExpanded = !sg.IsExpanded;
        };
        g.GestureRecognizers.Add(tap);

        return new VerticalStackLayout { Children = { new BoxView { HeightRequest = 1, Color = Theme.Border }, g } };
    }

    View BuildLectureRow()
    {
        var num = new Label { FontSize = 14, TextColor = Theme.Muted, WidthRequest = 30, VerticalOptions = LayoutOptions.Start };
        num.SetBinding(Label.TextProperty, nameof(LectureItem.Number));
        var title = new Label { FontSize = 14, TextColor = Theme.Text };
        title.SetBinding(Label.TextProperty, nameof(LectureItem.Title));
        var dur = new Label { FontSize = 12, TextColor = Theme.Muted };
        dur.SetBinding(Label.TextProperty, nameof(LectureItem.DurationText));
        var check = new Label { FontSize = 20, VerticalOptions = LayoutOptions.Center, Padding = new Thickness(12, 0, 0, 0) };
        check.SetBinding(Label.TextProperty, nameof(LectureItem.CheckText));
        check.SetBinding(Label.TextColorProperty, nameof(LectureItem.CheckColor));

        var row = new Grid
        {
            Padding = new Thickness(16, 12),
            ColumnDefinitions = { new(GridLength.Auto), new(GridLength.Star), new(GridLength.Auto) },
        };
        row.SetBinding(BackgroundColorProperty, nameof(LectureItem.RowColor));
        row.Add(num, 0, 0);
        row.Add(new VerticalStackLayout { Spacing = 4, Children = { title, dur } }, 1, 0);
        row.Add(check, 2, 0);

        var tapRow = new TapGestureRecognizer();
        tapRow.Tapped += (s, _) =>
        {
            if (((BindableObject)s!).BindingContext is LectureItem li) Load(li, autoplay: true);
        };
        row.GestureRecognizers.Add(tapRow);

        var tapCheck = new TapGestureRecognizer();
        tapCheck.Tapped += (s, _) =>
        {
            if (((BindableObject)s!).BindingContext is LectureItem li) SetCompleted(li, !li.IsCompleted);
        };
        check.GestureRecognizers.Add(tapCheck);
        return row;
    }

    // ---------- layout / fullscreen ----------
    bool _isFullscreen;

    void Relayout()
    {
        if (Width <= 0) return;
        bool full = Width > Height || _isFullscreen;
        _infoPanel.IsVisible = !full;
        _list.IsVisible = !full;
        Shell.SetNavBarIsVisible(this, !full);
        _videoBox.HeightRequest = full ? Height : Width * 9 / 16;
        SetSystemBarsVisible(!full);
    }

    void SetFullscreen(bool on)
    {
        _isFullscreen = on;
#if ANDROID
        var activity = Platform.CurrentActivity;
        if (activity != null)
            activity.RequestedOrientation = on
                ? Android.Content.PM.ScreenOrientation.SensorLandscape
                : Android.Content.PM.ScreenOrientation.Unspecified;
        _playerView?.SetFullscreenButtonState(on);
#endif
        Relayout();
    }

    static void SetSystemBarsVisible(bool visible)
    {
#if ANDROID
        var window = Platform.CurrentActivity?.Window;
        if (window == null) return;
        var ctrl = AndroidX.Core.View.WindowCompat.GetInsetsController(window, window.DecorView);
        if (ctrl == null) return;
        if (visible)
            ctrl.Show(AndroidX.Core.View.WindowInsetsCompat.Type.SystemBars());
        else
        {
            ctrl.SystemBarsBehavior = AndroidX.Core.View.WindowInsetsControllerCompat.BehaviorShowTransientBarsBySwipe;
            ctrl.Hide(AndroidX.Core.View.WindowInsetsCompat.Type.SystemBars());
        }
#endif
    }

    protected override bool OnBackButtonPressed()
    {
        if (_isFullscreen) { SetFullscreen(false); return true; }
        return base.OnBackButtonPressed();
    }

#if ANDROID
    AndroidX.Media3.UI.PlayerView? _playerView;

    /// <summary>Replace the toolkit's fullscreen button behaviour with our own (rotate + fill screen).</summary>
    void HookFullscreenButton()
    {
        if (_player.Handler?.PlatformView is not Android.Views.View root) return;
        _playerView = FindPlayerView(root);
        _playerView?.SetFullscreenButtonClickListener(new FullscreenListener(on => MainThread.BeginInvokeOnMainThread(() => SetFullscreen(on))));
        _playerView?.SetFullscreenButtonState(_isFullscreen);
    }

    static AndroidX.Media3.UI.PlayerView? FindPlayerView(Android.Views.View v)
    {
        if (v is AndroidX.Media3.UI.PlayerView pv) return pv;
        if (v is Android.Views.ViewGroup g)
            for (int i = 0; i < g.ChildCount; i++)
                if (g.GetChildAt(i) is { } c && FindPlayerView(c) is { } found) return found;
        return null;
    }

    sealed class FullscreenListener(Action<bool> onClick) : Java.Lang.Object, AndroidX.Media3.UI.PlayerView.IFullscreenButtonClickListener
    {
        public void OnFullscreenButtonClick(bool isFullScreen) => onClick(isFullScreen);
    }
#endif

    // ---------- playback ----------
    void Load(LectureItem item, bool autoplay)
    {
        SaveCurrentPosition();
        HideUpNext();

        if (_current != null) _current.IsActive = false;
        _current = item;
        item.IsActive = true;
        _state.Last = item.Lecture.Id;
        DataStore.Save();

        _lectureTitle.Text = $"{item.Lecture.Index}. {item.Lecture.Title}";
        _autoplayOnOpen = autoplay;
        _player.Source = MediaSource.FromFile(item.Lecture.FilePath);

        var group = _groups.First(g => g.All.Contains(item));
        if (!group.IsExpanded) group.IsExpanded = true;
        Dispatcher.Dispatch(() =>
        {
            try { _list.ScrollTo(item, group, ScrollToPosition.MakeVisible, false); } catch { }
        });
    }

    void OnMediaOpened(object? sender, EventArgs e)
    {
        MainThread.BeginInvokeOnMainThread(async () =>
        {
#if ANDROID
            HookFullscreenButton();
#endif
            if (_current == null) return;
            var dur = _player.Duration.TotalSeconds;
            if (dur > 0 && !_state.Durations.ContainsKey(_current.Lecture.Id))
            {
                _state.Durations[_current.Lecture.Id] = dur;
                _current.DurationText = DeviceStorage.FormatMinutes(dur);
            }
            if (_state.Positions.TryGetValue(_current.Lecture.Id, out var pos) && pos > 3 && (dur == 0 || pos < dur - 5))
            {
                try { await _player.SeekTo(TimeSpan.FromSeconds(pos), CancellationToken.None); } catch { }
            }
            if (_autoplayOnOpen) _player.Play();
        });
    }

    void OnPositionChanged(object? sender, MediaPositionChangedEventArgs e)
    {
        MainThread.BeginInvokeOnMainThread(() =>
        {
            if (_current == null) return;
            var dur = _player.Duration.TotalSeconds;
            var pos = e.Position.TotalSeconds;
            if (dur > 0 && pos / dur > 0.95 && !_current.IsCompleted) SetCompleted(_current, true);
            if ((DateTime.UtcNow - _lastSave).TotalSeconds > 5)
            {
                _state.Positions[_current.Lecture.Id] = pos;
                _lastSave = DateTime.UtcNow;
                DataStore.Save();
            }
        });
    }

    void OnMediaEnded(object? sender, EventArgs e)
    {
        MainThread.BeginInvokeOnMainThread(() =>
        {
            if (_current == null) return;
            SetCompleted(_current, true);
            _state.Positions[_current.Lecture.Id] = 0;
            DataStore.Save();

            var idx = _items.IndexOf(_current);
            if (idx + 1 >= _items.Count) return;
            var next = _items[idx + 1];
            _upNextTitle.Text = $"{next.Lecture.Index}. {next.Lecture.Title}";
            int n = 5;
            _countdown.Text = n.ToString();
            _upNext.IsVisible = true;
            _nextTimer = Dispatcher.CreateTimer();
            _nextTimer.Interval = TimeSpan.FromSeconds(1);
            _nextTimer.Tick += (_, _) =>
            {
                n--;
                _countdown.Text = n.ToString();
                if (n <= 0) { HideUpNext(); Load(next, autoplay: true); }
            };
            _nextTimer.Start();
        });
    }

    void HideUpNext()
    {
        _nextTimer?.Stop();
        _nextTimer = null;
        _upNext.IsVisible = false;
    }

    void PlayNeighbour(int delta)
    {
        if (_current == null) return;
        var i = _items.IndexOf(_current) + delta;
        if (i >= 0 && i < _items.Count) Load(_items[i], autoplay: true);
    }

    void SaveCurrentPosition()
    {
        if (_current == null) return;
        var pos = _player.Position.TotalSeconds;
        if (pos > 0) _state.Positions[_current.Lecture.Id] = pos;
        DataStore.Save();
    }

    // ---------- progress ----------
    void SetCompleted(LectureItem item, bool done)
    {
        item.IsCompleted = done;
        if (done) _state.Completed[item.Lecture.Id] = true;
        else _state.Completed.Remove(item.Lecture.Id);
        DataStore.Save();
        UpdateProgress();
        UpdateGroupMeta(_groups.First(g => g.All.Contains(item)));
    }

    void UpdateProgress()
    {
        int done = _items.Count(i => i.IsCompleted);
        _progressBar.Progress = _items.Count == 0 ? 0 : (double)done / _items.Count;
        _progressText.Text = $"{done} of {_items.Count} lectures complete";
    }

    void UpdateGroupMeta(SectionGroup g)
    {
        int done = g.All.Count(i => i.IsCompleted);
        double total = g.All.Sum(i => _state.Durations.GetValueOrDefault(i.Lecture.Id));
        g.Meta = total > 0 ? $"{done} / {g.All.Count} | {DeviceStorage.FormatTotal(total)}" : $"{done} / {g.All.Count}";
    }

    async Task ProbeDurationsAsync(CancellationToken ct)
    {
        var todo = _items.Where(i => !_state.Durations.ContainsKey(i.Lecture.Id)).ToList();
        if (todo.Count == 0) return;
        foreach (var item in todo)
        {
            if (ct.IsCancellationRequested) return;
            var d = await Task.Run(() => DeviceStorage.GetDurationSeconds(item.Lecture.FilePath), ct);
            if (d <= 0) continue;
            _state.Durations[item.Lecture.Id] = d;
            MainThread.BeginInvokeOnMainThread(() => item.DurationText = DeviceStorage.FormatMinutes(d));
        }
        DataStore.Save();
        MainThread.BeginInvokeOnMainThread(() => { foreach (var g in _groups) UpdateGroupMeta(g); });
    }

    // ---------- lifecycle ----------
    protected override void OnDisappearing()
    {
        base.OnDisappearing();
        if (_isFullscreen) SetFullscreen(false);
        SetSystemBarsVisible(true);
        if (Navigation.NavigationStack.Contains(this)) { _player.Pause(); SaveCurrentPosition(); return; }

        // Page was popped: release the player.
        SaveCurrentPosition();
        _cts.Cancel();
        HideUpNext();
        _player.Stop();
        _player.Handler?.DisconnectHandler();
    }
}
