@echo off
cd /d "%~dp0"
where git >nul 2>nul
if errorlevel 1 (
  echo Git is not installed. Get it from https://git-scm.com/download/win and run this again.
  pause
  exit /b 1
)
if not exist .git git init -b main
git config user.name >nul 2>nul
if errorlevel 1 git config user.name "ghunja"
git config user.email >nul 2>nul
if errorlevel 1 git config user.email "ghunja@users.noreply.github.com"
git remote get-url origin >nul 2>nul
if not errorlevel 1 goto send
echo Paste the link of your ghunja repository, for example https://github.com/yourname/ghunja
set /p REPO=Link: 
echo %REPO% | findstr /i "ghunja" >nul
if errorlevel 1 (
  echo That link does not look like the ghunja repository. Nothing was sent.
  pause
  exit /b 1
)
git remote add origin "%REPO%"
:send
git add -A
rem Windows does not keep the "may run" mark that GitHub needs on these two files.
git update-index --chmod=+x tools/publish-log.sh tools/phone-check.sh
git commit -m "Update Ghunja"
git rev-parse --verify origin/main >nul 2>nul
if not errorlevel 1 goto up
echo Looking at GitHub...
git -c http.lowSpeedLimit=100 -c http.lowSpeedTime=30 fetch origin main
if not errorlevel 1 git merge origin/main --allow-unrelated-histories -X ours -m "Join with GitHub"
:up
set N=0
:try
set /a N+=1
echo.
echo Sending to GitHub, try %N% of 20. Leave this window open: it keeps trying by itself.
git -c http.lowSpeedLimit=100 -c http.lowSpeedTime=30 push --progress -u origin main
if not errorlevel 1 goto done
if %N% geq 20 goto failed
echo GitHub did not answer. Trying again in 5 seconds...
timeout /t 5 /nobreak >nul
goto try
:failed
echo.
echo Sending FAILED 20 times. Try another network or a VPN, then run this again.
pause
exit /b 1
:done
echo.
echo Done. GitHub is building the app now.
pause
