namespace CoursePlayer.Mobile.Pages;

public static class Theme
{
    public static readonly Color Header = Color.FromArgb("#1C1D1F");
    public static readonly Color Purple = Color.FromArgb("#A435F0");
    public static readonly Color PurpleDark = Color.FromArgb("#8710D8");
    public static readonly Color Text = Color.FromArgb("#2D2F31");
    public static readonly Color Muted = Color.FromArgb("#6A6F73");
    public static readonly Color Border = Color.FromArgb("#D1D7DC");
    public static readonly Color SectionBg = Color.FromArgb("#F7F9FA");

    public static Button PrimaryButton(string text) => new()
    {
        Text = text,
        BackgroundColor = Purple,
        TextColor = Colors.White,
        FontAttributes = FontAttributes.Bold,
        CornerRadius = 4,
        HorizontalOptions = LayoutOptions.Center,
        Padding = new Thickness(20, 10),
    };
}
