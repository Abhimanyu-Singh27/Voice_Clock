
    // Unconditional Instant Tab Switching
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
      var overlays = ['settingsView', 'aboutView', 'softwareUpdateView', 'timezoneView', 'optionsDialogModal', 'locationPrivacyModal', 'privacyPolicyModal', 'dateTimeModal'];
      for (var k = 0; k < overlays.length; k++) {
        var el = document.getElementById(overlays[k]);
        if (el) el.classList.add('hidden');
      }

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
