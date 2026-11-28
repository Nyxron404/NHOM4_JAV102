@echo off
chcp 65001 >nul
cd /d "%~dp0"
echo Dang tai 8 anh san pham ve thu muc nay...

curl -L -s -o "CAU-DAT-BOURBON-WASHED.jpg" "https://images.unsplash.com/photo-1743356629215-abb470447e71?w=1200&q=85&fm=jpg" && echo   OK  CAU-DAT-BOURBON-WASHED.jpg || echo   LOI CAU-DAT-BOURBON-WASHED.jpg
curl -L -s -o "CAU-DAT-TYPICA-HONEY.jpg" "https://images.unsplash.com/photo-1690983327198-f8d20e945f88?w=1200&q=85&fm=jpg" && echo   OK  CAU-DAT-TYPICA-HONEY.jpg || echo   LOI CAU-DAT-TYPICA-HONEY.jpg
curl -L -s -o "KHE-SANH-CATIMOR-NATURAL.jpg" "https://images.unsplash.com/photo-1741012253421-365cf4c78083?w=1200&q=85&fm=jpg" && echo   OK  KHE-SANH-CATIMOR-NATURAL.jpg || echo   LOI KHE-SANH-CATIMOR-NATURAL.jpg
curl -L -s -o "KHE-SANH-ROBUSTA-HONEY.jpg" "https://images.unsplash.com/photo-1663123459145-792ecee0fc23?w=1200&q=85&fm=jpg" && echo   OK  KHE-SANH-ROBUSTA-HONEY.jpg || echo   LOI KHE-SANH-ROBUSTA-HONEY.jpg
curl -L -s -o "SON-LA-CATIMOR-WASHED.jpg" "https://images.unsplash.com/photo-1703646615591-7a5deb4276ea?w=1200&q=85&fm=jpg" && echo   OK  SON-LA-CATIMOR-WASHED.jpg || echo   LOI SON-LA-CATIMOR-WASHED.jpg
curl -L -s -o "SON-LA-TYPICA-NATURAL.jpg" "https://images.unsplash.com/photo-1703646618632-5eeb27fc6734?w=1200&q=85&fm=jpg" && echo   OK  SON-LA-TYPICA-NATURAL.jpg || echo   LOI SON-LA-TYPICA-NATURAL.jpg
curl -L -s -o "TAY-NGUYEN-ROBUSTA-NATURAL.jpg" "https://images.unsplash.com/photo-1698061700649-4c6425ebdbec?w=1200&q=85&fm=jpg" && echo   OK  TAY-NGUYEN-ROBUSTA-NATURAL.jpg || echo   LOI TAY-NGUYEN-ROBUSTA-NATURAL.jpg
curl -L -s -o "TAY-NGUYEN-ROBUSTA-WASHED.jpg" "https://images.unsplash.com/photo-1741994042855-48baa6a524b6?w=1200&q=85&fm=jpg" && echo   OK  TAY-NGUYEN-ROBUSTA-WASHED.jpg || echo   LOI TAY-NGUYEN-ROBUSTA-WASHED.jpg

echo.
echo Xong. Vao web: San pham ^> chon san pham ^> tab Anh ^> Tai anh len.
pause
