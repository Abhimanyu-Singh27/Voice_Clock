
    // 1. Guaranteed Instant Tab Switching
    window.switchToTab = function(tabId) {
      if (!tabId) return;
      var allTabBtns = document.querySelectorAll('.bottom-nav .tab-btn');
      var allTabContents = document.querySelectorAll('.tab-content');

      for (var i = 0; i < allTabBtns.length; i++) {
        var b = allTabBtns[i];
        if (b.getAttribute('data-tab') === tabId) {
          b.classList.add('active');
        } else {
          b.classList.remove('active');
        }
      }

      for (var j = 0; j < allTabContents.length; j++) {
        var c = allTabContents[j];
        if (c.id === tabId) {
          c.classList.add('active');
        } else {
          c.classList.remove('active');
        }
      }

      // Close any active overlay views/modals
      var overlays = ['settingsView', 'aboutView', 'softwareUpdateView', 'timezoneView', 'optionsDialogModal', 'locationPrivacyModal', 'privacyPolicyModal', 'dateTimeModal', 'alarmHealthView', 'notificationsView', 'vcAccountCreateView', 'vcOtpVerifyView', 'remindFamilyHubView'];
      for (var k = 0; k < overlays.length; k++) {
        var el = document.getElementById(overlays[k]);
        if (el) el.classList.add('hidden');
      }
      var sb = document.getElementById('remindFamilySidebar');
      if (sb) sb.classList.add('hidden');
      var sbo = document.getElementById('familySidebarOverlay');
      if (sbo) sbo.classList.add('hidden');

      // Reset forms to list view
      if (tabId === 'alarmTab') {
        var af = document.getElementById('alarmFormView');
        var ae = document.getElementById('alarmEditView');
        var al = document.getElementById('alarmListView');
        if (af) af.classList.add('hidden');
        if (ae) ae.classList.add('hidden');
        if (al) al.classList.remove('hidden');
      } else if (tabId === 'taskTab') {
        var tf = document.getElementById('taskFormView');
        var te = document.getElementById('taskEditView');
        var tl = document.getElementById('taskListView');
        if (tf) tf.classList.add('hidden');
        if (te) te.classList.add('hidden');
        if (tl) tl.classList.remove('hidden');
      }
    };

    // 2. Document event delegation for bottom-nav clicks
    document.addEventListener('click', function(e) {
      var btn = e.target.closest('.bottom-nav .tab-btn');
      if (btn && btn.getAttribute('data-tab')) {
        e.preventDefault();
        window.switchToTab(btn.getAttribute('data-tab'));
      }
    });

    // Updates are installed as signed APKs. Discard legacy downloaded assets.
    try {
      localStorage.removeItem('vc_ota_js');
      localStorage.removeItem('vc_ota_css');
      if (!localStorage.getItem('vc_installed_version')) {
        localStorage.setItem('vc_installed_version', '1.1.1');
      }
    } catch (err) {}
