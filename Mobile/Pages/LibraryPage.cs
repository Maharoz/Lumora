using CommunityToolkit.Maui.Storage;
using CoursePlayer.Mobile.Services;

namespace CoursePlayer.Mobile.Pages;

/// <summary>"My learning" – list of added courses with progress.</summary>
public class LibraryPage : ContentPage
{
    readonly CollectionView _list;
    readonly VerticalStackLayout _empty;

    public LibraryPage()
    {
        Title = "My learning";
        BackgroundColor = Colors.White;
        Shell.SetNavBarIsVisible(this, false);

        var header = new Grid
        {
            BackgroundColor = Theme.Header,
            Padding = new Thickness(16, 14),
            ColumnDefinitions = { new(GridLength.Star), new(GridLength.Auto) },
        };
        header.Add(new HorizontalStackLayout
        {
            Spacing = 8,
            VerticalOptions = LayoutOptions.Center,
            Children =
            {
                new Image { Source = "logo.png", WidthRequest = 30, HeightRequest = 30, VerticalOptions = LayoutOptions.Center },
                new Label { Text = "lumora", TextColor = Color.FromArgb("#E9D5FF"), FontSize = 22, FontAttributes = FontAttributes.Bold, VerticalOptions = LayoutOptions.Center },
            }
        });
        var add = new Button
        {
            Text = "+ Add course",
            BackgroundColor = Colors.Transparent,
            TextColor = Colors.White,
            BorderColor = Colors.White,
            BorderWidth = 1,
            CornerRadius = 4,
            FontAttributes = FontAttributes.Bold,
            FontSize = 14,
            Padding = new Thickness(12, 6),
        };
        add.Clicked += async (_, _) => await AddCourseAsync();
        header.Add(add, 1, 0);

        var title = new Label
        {
            Text = "My learning",
            FontFamily = "serif",
            FontSize = 30,
            FontAttributes = FontAttributes.Bold,
            TextColor = Theme.Text,
            Margin = new Thickness(16, 20, 16, 8),
        };

        _empty = new VerticalStackLayout
        {
            Padding = 32,
            Spacing = 16,
            IsVisible = false,
            Children =
            {
                new Label
                {
                    Text = "No courses yet.\nAdd a folder that contains your downloaded course. Sub-folders become sections and video files become lectures.",
                    TextColor = Theme.Muted, HorizontalTextAlignment = TextAlignment.Center, FontSize = 15,
                },
            }
        };
        var emptyBtn = Theme.PrimaryButton("Add a course folder");
        emptyBtn.Clicked += async (_, _) => await AddCourseAsync();
        _empty.Add(emptyBtn);

        _list = new CollectionView
        {
            SelectionMode = SelectionMode.None,
            ItemTemplate = new DataTemplate(BuildCard),
        };

        var root = new Grid { RowDefinitions = { new(GridLength.Auto), new(GridLength.Auto), new(GridLength.Star) } };
        root.Add(header, 0, 0);
        root.Add(title, 0, 1);
        root.Add(_list, 0, 2);
        root.Add(_empty, 0, 2);
        Content = root;
    }

    View BuildCard()
    {
        var thumb = new Grid
        {
            WidthRequest = 96,
            HeightRequest = 64,
            Background = new LinearGradientBrush(new GradientStopCollection
            {
                new(Color.FromArgb("#5624D0"), 0), new(Theme.Purple, 1)
            }, new Point(0, 0), new Point(1, 1)),
        };
        var initial = new Label { TextColor = Colors.White, FontSize = 28, FontAttributes = FontAttributes.Bold, HorizontalOptions = LayoutOptions.Center, VerticalOptions = LayoutOptions.Center };
        initial.SetBinding(Label.TextProperty, nameof(CourseCard.Initial));
        thumb.Add(initial);

        var name = new Label { FontAttributes = FontAttributes.Bold, FontSize = 15, TextColor = Theme.Text, MaxLines = 2, LineBreakMode = LineBreakMode.TailTruncation };
        name.SetBinding(Label.TextProperty, nameof(CourseCard.Title));
        var bar = new ProgressBar { ProgressColor = Theme.Purple, HeightRequest = 4 };
        bar.SetBinding(ProgressBar.ProgressProperty, nameof(CourseCard.Progress));
        var meta = new Label { FontSize = 12, TextColor = Theme.Muted };
        meta.SetBinding(Label.TextProperty, nameof(CourseCard.Meta));

        var grid = new Grid
        {
            Padding = new Thickness(16, 12),
            ColumnSpacing = 12,
            ColumnDefinitions = { new(GridLength.Auto), new(GridLength.Star) },
            BackgroundColor = Colors.White,
        };
        grid.Add(thumb, 0, 0);
        grid.Add(new VerticalStackLayout { Spacing = 6, VerticalOptions = LayoutOptions.Center, Children = { name, bar, meta } }, 1, 0);

        var tap = new TapGestureRecognizer();
        tap.Tapped += async (s, _) =>
        {
            if (((BindableObject)s!).BindingContext is CourseCard c) await OpenCourseAsync(c.Root);
        };
        grid.GestureRecognizers.Add(tap);

        var remove = new SwipeItem { Text = "Remove", BackgroundColor = Color.FromArgb("#B32D0F") };
        remove.Invoked += (s, _) =>
        {
            if (((BindableObject)s!).BindingContext is CourseCard c) { DataStore.Remove(c.Root); Refresh(); }
        };
        var swipe = new SwipeView { RightItems = new SwipeItems { remove }, Content = grid };

        return new VerticalStackLayout
        {
            Children = { swipe, new BoxView { HeightRequest = 1, Color = Theme.Border } }
        };
    }

    protected override void OnAppearing()
    {
        base.OnAppearing();
        Refresh();
    }

    void Refresh()
    {
        var cards = DataStore.Data.Recent
            .Where(Directory.Exists)
            .Select(root =>
            {
                var st = DataStore.StateFor(root);
                return new CourseCard
                {
                    Root = root,
                    Title = Path.GetFileName(root.TrimEnd('/')),
                    Total = CourseScanner.CountLectures(root),
                    Done = st.Completed.Count,
                };
            }).ToList();
        _list.ItemsSource = cards;
        _empty.IsVisible = cards.Count == 0;
        _list.IsVisible = cards.Count > 0;
    }

    async Task AddCourseAsync()
    {
        if (!await DeviceStorage.EnsureAccessAsync(this)) return;
        try
        {
            var result = await FolderPicker.Default.PickAsync(CancellationToken.None);
            if (!result.IsSuccessful || result.Folder is null) return;
            await OpenCourseAsync(result.Folder.Path);
        }
        catch (Exception ex)
        {
            await DisplayAlertAsync("Could not open folder", ex.Message, "OK");
        }
    }

    async Task OpenCourseAsync(string root)
    {
        if (!DeviceStorage.HasAccess() && !await DeviceStorage.EnsureAccessAsync(this)) return;
        if (!Directory.Exists(root))
        {
            await DisplayAlertAsync("Folder not found", root, "OK");
            return;
        }
        var course = await Task.Run(() => CourseScanner.Scan(root));
        if (!course.AllLectures.Any())
        {
            await DisplayAlertAsync("No videos", "No video files were found in this folder.", "OK");
            return;
        }
        DataStore.AddRecent(root);
        await Navigation.PushAsync(new CoursePage(course));
    }
}
