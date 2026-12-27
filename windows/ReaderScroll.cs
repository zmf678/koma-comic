using System;
using System.Collections.Generic;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Controls.Primitives;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using System.Windows.Threading;

namespace KomaComic.Windows
{
    internal sealed partial class KomaMainWindow
    {
        private readonly DispatcherTimer _progressTimer = new DispatcherTimer { Interval = TimeSpan.FromMilliseconds(400) };
        private readonly Dictionary<int, Image> _activeScrollImages = new Dictionary<int, Image>();
        private bool _settingSeekSlider;
        private int _scrollOffset;
        private int _pendingScrollPage = -1;
        private int _scrollLayoutVersion;
        private double _scrollWidth;
        private double[] _scrollRatios = new double[0];

        private bool InScrollMode()
        {
            return _readerOpen && _readerScrollViewer.Visibility == Visibility.Visible &&
                _readerPages.Count > 0 && _readerPages.Count == _readerScrollStack.Children.Count;
        }

        private void FlushReaderProgress()
        {
            if (!_progressTimer.IsEnabled) return;
            _progressTimer.Stop();
            _services.SaveState();
        }

        private void SetReaderPageLabel(int page)
        {
            int total = _readerPages.Count;
            _settingSeekSlider = true;
            try
            {
                _readerSeekSlider.Maximum = Math.Max(1, total);
                _readerSeekSlider.Value = Math.Min(Math.Max(1, page + 1), Math.Max(1, total));
            }
            finally { _settingSeekSlider = false; }
            string label = total == 0 ? "0/0" : string.Format("{0}/{1}", page + 1, total);
            _readerSeekText.Text = _readerPageBadgeText.Text = label;
        }

        private void ResetReaderScroll()
        {
            ++_scrollLayoutVersion;
            _pendingScrollPage = -1;
            _scrollOffset = 0;
            _activeScrollImages.Clear();
            _scrollRatios = new double[0];
            _readerScrollStack.Children.Clear();
        }

        private double ScrollPageWidth()
        {
            double actual = _readerScrollViewer.ViewportWidth;
            return actual > 1 ? Math.Min(980, actual) : 980;
        }

        private void ResizeScrollPage(int index)
        {
            Image image = (Image)_readerScrollStack.Children[index];
            image.Width = _scrollWidth;
            image.Height = Math.Max(1, Math.Round(_scrollWidth * _scrollRatios[index]));
        }

        private void BuildScrollPages(int count)
        {
            int offset = _scrollOffset;
            ResetReaderScroll();
            _scrollWidth = ScrollPageWidth();
            _scrollRatios = new double[count];
            for (int i = 0; i < count; i++)
            {
                Image image = new Image { Stretch = Stretch.Uniform, Margin = new Thickness(0, 0, 0, 4) };
                RenderOptions.SetBitmapScalingMode(image, BitmapScalingMode.HighQuality);
                _readerScrollStack.Children.Add(image);
                _scrollRatios[i] = 1.35;
                ResizeScrollPage(i);
            }
            SeekScrollPage(_readerPageIdx, offset);
        }

        // Keep a page-relative anchor across resizes and late image decodes. The actual layout
        // includes DPI rounding, so computing page * average height would drift on long chapters.
        private void SeekScrollPage(int page, int offset)
        {
            if (!InScrollMode()) return;
            _pendingScrollPage = page;
            _scrollOffset = offset;
            int version = ++_scrollLayoutVersion;
            Dispatcher.BeginInvoke(DispatcherPriority.Loaded, new Action(delegate
            {
                if (version != _scrollLayoutVersion || !InScrollMode()) return;
                _readerScrollViewer.UpdateLayout();
                if (version != _scrollLayoutVersion || _readerScrollViewer.ViewportHeight <= 0) return;
                Image target = (Image)_readerScrollStack.Children[page];
                Rect slot = LayoutInformation.GetLayoutSlot(target);
                double y = slot.Top + Math.Max(1, slot.Height - target.Margin.Bottom) * offset / 1000.0;
                double requested = Math.Min(_readerScrollViewer.ScrollableHeight, y * _readerZoomTransform.ScaleY);
                _readerScrollViewer.ScrollToVerticalOffset(requested);
                _readerScrollViewer.UpdateLayout();
                if (version != _scrollLayoutVersion) return;
                _pendingScrollPage = -1;
                // A queued scroll command may take another layout pass to reach the viewport.
                if (Math.Abs(_readerScrollViewer.VerticalOffset - requested) < 1) UpdateScrollWindow();
            }));
        }

        private void OnReaderScrolled(object sender, ScrollChangedEventArgs e)
        {
            if (!InScrollMode() || _readerScrollViewer.ViewportHeight <= 0) return;
            if (Math.Abs(ScrollPageWidth() - _scrollWidth) > 0.5)
            {
                _scrollWidth = ScrollPageWidth();
                for (int i = 0; i < _scrollRatios.Length; ++i) ResizeScrollPage(i);
                SeekScrollPage(_readerPageIdx, _scrollOffset);
                return;
            }
            if (_pendingScrollPage >= 0)
            {
                if (e.ViewportHeightChange != 0) SeekScrollPage(_pendingScrollPage, _scrollOffset);
                return;
            }
            UpdateScrollWindow();
        }

        private int FirstPageAt(double y)
        {
            int low = 0, high = _readerScrollStack.Children.Count - 1;
            while (low < high)
            {
                int middle = low + (high - low) / 2;
                Image image = (Image)_readerScrollStack.Children[middle];
                // Before decode an Image has zero ActualHeight and is centred in its slot.
                // The slot itself already has the correct position and reserved height.
                if (LayoutInformation.GetLayoutSlot(image).Bottom - image.Margin.Bottom <= y) low = middle + 1;
                else high = middle;
            }
            return low;
        }

        private void UpdateScrollWindow()
        {
            if (!InScrollMode() || _pendingScrollPage >= 0 || _readerScrollViewer.ViewportHeight <= 0) return;
            double scale = _readerZoomTransform.ScaleY;
            double y = _readerScrollViewer.VerticalOffset / scale;
            int first = FirstPageAt(y);
            int last = FirstPageAt(y + (_readerScrollViewer.ViewportHeight - 0.5) / scale);
            Image leading = (Image)_readerScrollStack.Children[first];
            Rect slot = LayoutInformation.GetLayoutSlot(leading);
            int offset = (int)Math.Round(1000 * (y - slot.Top) / Math.Max(1, slot.Height - leading.Margin.Bottom));
            _scrollOffset = Math.Max(0, Math.Min(999, offset));
            _readerPageIdx = first;
            SetReaderPageLabel(first);
            if (leading.Source != null) SaveReaderProgress();
            int ahead = GetActiveReaderProfile().PrefetchPages;
            int start = Math.Max(0, first - Math.Min(1, ahead));
            int end = Math.Min(_readerPages.Count - 1, last + ahead);
            foreach (int index in new List<int>(_activeScrollImages.Keys))
            {
                if (index >= start && index <= end) continue;
                Image expired = _activeScrollImages[index];
                expired.Source = null;
                expired.Tag = null;
                _activeScrollImages.Remove(index);
            }
            for (int i = first; i <= end; i++) EnsureScrollImage(i);
            if (start < first) EnsureScrollImage(start);
            UpdateCommentButton();
            QueueVisibleTranslation();
        }

        private async void EnsureScrollImage(int index)
        {
            if (_activeScrollImages.ContainsKey(index)) return;
            int request = _readerRenderRequest;
            Image target = (Image)_readerScrollStack.Children[index];
            _activeScrollImages[index] = target;
            BitmapImage bitmap = null;
            try { bitmap = await LoadReaderBitmapAsync(_readerPages[index], index, _readerPages); }
            catch (Exception ex) { System.Diagnostics.Debug.WriteLine(ex.Message); }
            Image active;
            if (request != _readerRenderRequest || !InScrollMode() ||
                !_activeScrollImages.TryGetValue(index, out active) || active != target) return;
            if (bitmap == null)
            {
                _activeScrollImages.Remove(index);
                if (index == _readerPageIdx)
                    ShowReaderMessage("第 " + (index + 1) + " 页图片加载失败", RenderCurrentReaderPagesAsync);
                return;
            }
            double ratio = (double)bitmap.PixelHeight / Math.Max(1, bitmap.PixelWidth);
            if (Math.Abs(_scrollRatios[index] - ratio) > 0.00001)
            {
                _scrollRatios[index] = ratio;
                ResizeScrollPage(index);
                if (index <= _readerPageIdx) SeekScrollPage(_readerPageIdx, _scrollOffset);
            }
            target.Source = bitmap;
            target.Tag = new ReaderImageState { Original = bitmap, PageIndex = index };
            if (index == _readerPageIdx)
            {
                _readerPageReady = true;
                _readerLoadingBox.Visibility = Visibility.Collapsed;
                StartReadingClock();
                SaveReaderProgress();
            }
            QueueVisibleTranslation();
        }

    }
}
