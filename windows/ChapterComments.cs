using System;
using System.Collections.Generic;
using System.Linq;
using System.Threading.Tasks;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;

namespace KomaComic.Windows
{
    internal sealed class ChapterDiscussion
    {
        public List<ChapterPost> comments { get; set; }
        public int maxPage { get; set; }
    }
    internal sealed class ChapterPost
    {
        public string userName { get; set; }
        public string time { get; set; }
        public string content { get; set; }
    }

    internal sealed partial class VeneraJsRunner
    {
        internal Task<bool> SupportsChapterComments(SourceItem item)
        {
            return LoadBrowseDataAsync<bool>(item, "return window.__supportsChapterComments(src);");
        }

        internal Task<ChapterDiscussion> LoadChapterComments(SourceItem source, string comic, string episode, int page)
        {
            var json = JsonUtil.CreateSerializer();
            return LoadBrowseDataAsync<ChapterDiscussion>(source, "return window.__sourceChapterComments(src, " +
                json.Serialize(comic) + ", " + json.Serialize(episode) + ", " + page + ");");
        }
    }

    internal sealed partial class KomaMainWindow
    {
        private bool _supportsComments;
        private int _commentsRequest;
        private Button _openDiscussion;
        private Border _discussion;
        private StackPanel _posts;
        private TextBlock _discussionTitle;
        private ScrollViewer _postsView;
        private Button _olderPosts, _newerPosts, _nextEpisode;
        private int _commentsPage;

        private void BuildDiscussion(Grid overlay)
        {
            _openDiscussion = UiTheme.MakeButton("查看本话评论", true, false);
            _openDiscussion.HorizontalAlignment = HorizontalAlignment.Right;
            _openDiscussion.VerticalAlignment = VerticalAlignment.Bottom;
            _openDiscussion.Margin = new Thickness(0, 0, 28, 100);
            _openDiscussion.Visibility = Visibility.Collapsed;
            _openDiscussion.Click += delegate { ShowDiscussionPage(1); };
            overlay.Children.Add(_openDiscussion);
            _discussion = new Border { Background = new SolidColorBrush(Color.FromRgb(17, 23, 35)),
                Visibility = Visibility.Collapsed, Padding = new Thickness(42, 32, 42, 32) };
            var layout = new DockPanel { MaxWidth = 820 };
            _discussionTitle = new TextBlock { FontSize = 21, FontWeight = FontWeights.Bold, Foreground = Brushes.White,
                TextTrimming = TextTrimming.CharacterEllipsis, Margin = new Thickness(0, 0, 0, 20) };
            DockPanel.SetDock(_discussionTitle, Dock.Top);
            layout.Children.Add(_discussionTitle);
            var actions = new StackPanel { Orientation = Orientation.Horizontal, HorizontalAlignment = HorizontalAlignment.Center };
            var back = UiTheme.MakeButton("返回阅读", false, false);
            _olderPosts = UiTheme.MakeButton("上一页", false, false);
            _newerPosts = UiTheme.MakeButton("下一页", false, false);
            _nextEpisode = UiTheme.MakeButton("下一话", true, false);
            foreach (Button b in new[] { back, _olderPosts, _newerPosts, _nextEpisode })
            {
                b.Margin = new Thickness(5, 15, 5, 0);
                actions.Children.Add(b);
            }
            back.Click += delegate { CloseDiscussion(); };
            _olderPosts.Click += delegate { ShowDiscussionPage(_commentsPage - 1); };
            _newerPosts.Click += delegate { ShowDiscussionPage(_commentsPage + 1); };
            _nextEpisode.Click += delegate { LoadOnlineChapterAsync(_readerChapterIdx + 1, 0); };
            DockPanel.SetDock(actions, Dock.Bottom);
            layout.Children.Add(actions);
            _posts = new StackPanel();
            _postsView = new ScrollViewer { Content = _posts, VerticalScrollBarVisibility = ScrollBarVisibility.Auto };
            layout.Children.Add(_postsView);
            _discussion.Child = layout;
            Panel.SetZIndex(_discussion, 150);
            overlay.Children.Add(_discussion);
        }

        private void CloseDiscussion()
        {
            ++_commentsRequest;
            _discussion.Visibility = Visibility.Collapsed;
            _posts.Children.Clear();
            UpdateCommentButton();
        }

        private void UpdateCommentButton()
        {
            if (_openDiscussion == null) return;
            bool visible = _readerOpen && _supportsComments && !_readerIsLocal && _readerPages.Count > 0 &&
                GetActiveReaderProfile().ShowCommentPage && _discussion.Visibility != Visibility.Visible;
            if (visible && InScrollMode()) visible = _readerScrollViewer.ViewportHeight > 0 &&
                _readerScrollViewer.VerticalOffset >= _readerScrollViewer.ScrollableHeight - 1;
            else if (visible) visible = _readerPageIdx == _readerPages.Count - 1 ||
                CurrentReaderImages().Any(view => view.Tag is ReaderImageState && ((ReaderImageState)view.Tag).PageIndex == _readerPages.Count - 1);
            _openDiscussion.Visibility = visible ? Visibility.Visible : Visibility.Collapsed;
        }

        private bool TryDiscussionAtEnd()
        {
            UpdateCommentButton();
            if (_openDiscussion.Visibility != Visibility.Visible) return false;
            ShowDiscussionPage(1);
            return true;
        }

        private async void ShowDiscussionPage(int page)
        {
            if (!_readerOpen || !_supportsComments || _readerIsLocal || page < 1) return;
            int request = ++_commentsRequest;
            _commentsPage = page;
            var chapter = _readerChapters[_readerChapterIdx];
            _discussionTitle.Text = chapter.Title + "  ·  单话评论  /  " + page;
            _discussion.Visibility = Visibility.Visible;
            _openDiscussion.Visibility = Visibility.Collapsed;
            _posts.Children.Clear();
            _postsView.ScrollToTop();
            _posts.Children.Add(PostText("正在读取评论…", false));
            _olderPosts.IsEnabled = page > 1;
            _newerPosts.IsEnabled = false;
            _nextEpisode.Visibility = _readerChapterIdx + 1 < _readerChapters.Count ? Visibility.Visible : Visibility.Collapsed;
            try
            {
                SourceItem source = _services.Sources.Find(item => item.Key == _readerComic.SourceKey);
                var result = await _jsRunner.LoadChapterComments(source, _readerComic.Id, chapter.Id, page);
                if (request != _commentsRequest) return;
                _posts.Children.Clear();
                if (result.comments.Count == 0) _posts.Children.Add(PostText("本页暂无评论", false));
                foreach (var comment in result.comments)
                {
                    _posts.Children.Add(PostText(comment.userName + "    " + comment.time, true));
                    _posts.Children.Add(PostText(comment.content, false));
                }
                _newerPosts.IsEnabled = result.maxPage > page;
            }
            catch (Exception error)
            {
                if (request != _commentsRequest) return;
                _posts.Children.Clear();
                _posts.Children.Add(PostText("评论加载失败，" + error.Message.Split('\n')[0], false));
                var retry = UiTheme.MakeButton("重试", true, false);
                retry.Click += delegate { ShowDiscussionPage(page); };
                _posts.Children.Add(retry);
            }
        }

        private static TextBlock PostText(string text, bool heading)
        {
            return new TextBlock { Text = text, TextWrapping = TextWrapping.Wrap, FontSize = heading ? 13 : 16,
                Foreground = heading ? Brushes.LightSkyBlue : Brushes.White, Margin = new Thickness(0, 3, 16, heading ? 5 : 22) };
        }
    }
}
