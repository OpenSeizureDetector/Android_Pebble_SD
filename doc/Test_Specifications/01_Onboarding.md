# Onboarding Test Specifications


1. First Run:  Onboarding activity should be displayed.
2. Second and Subsequent Runs:  Onboarding activity bypassed and StartUp Activity displayed
3. If User De-Selects the General->Disable Welcome Screens setting, then Onboarding activity should be displayed on next run.




1.  Back and Next buttons should be enabled and disabled appropriately - re-check after each change to the UI.  Next button should only be disabled if the user has not entered data for the screen currently being displayed.

1. DataSource Screen:

   - If "Phone" is selected, next button is enabled and goes to Algorithm selection screen.
   - If "Garmin" is selected, next button is enabled, and goes to Garmin Config screen
   - If "PineTime" is selected, next button is enabled, and goes to PineTime Config screen.
   - If "Network" is selected, next button is enabled, and goes to network config screen.

1. Garmin Config Screen:

   - Display "install watch app" button which opens web page.
   - "Next" button is enabled and goes to Algorithms Screen

1. PineTime Config Screen:

   - Checks to see if PineTime Updater App is installed.  If not, button to install it is enabled.
   - Presents 'Search for Watch screen'
   - Checks to see if selected device is running OSD Firmware, and if it is up to date.  If not, option to install/update firmware is enabled.
   - Once device is selected, and is running OSD firmware, Next button is enabled, which goes to algorithms screen.

1. Network Config Screen
   - Presents 'Search for OSD Device' button, and Enter IP Address text box.
   - When IP Address is entered (from either search or manual entry), it validates that it is pointing to a device on the network that is running OSD
   - If it is not running OSD, message is displayed to warn the user and Next button is disabled.
   - If it is running OSD, if it returns 200, next button is enabled.
   - If it returns 401, it shows the user that authentication is required and enables authentication buttons.
   - On successful authentication, 'Next' button is enabled, which goes to algorithms screen.


1.  Algorithms Screen
   - If no algorithms are selected, 'Next' button is disabled.
   - On selection of an algorithm, the 'Next' button is enabled, which goes to the final screen.

1.  Final welcome screen
   - Get Started button exits onboarding activity and starts StartupActivity