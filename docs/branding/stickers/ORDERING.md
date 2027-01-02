# Ordering the stickers at Flyeralarm

How to order the print files in this directory. [BRANDING.md](../../BRANDING.md) § Stickers describes the designs, and [README.md](README.md) says where each one goes. `scripts/build-stickers.sh` builds them.

## Before the first order

**Orientation is not a problem.** The print files are landscape pages with no page rotation. Flyeralarm accepts that: "Die Ausrichtung des
Formats muss bereits im Layoutprogramm entsprechend angelegt werden – keine Drehungen der Seiten im Druck-PDF anwenden!" All pages of one file must
have the same orientation.

**The bleed matches the datasheets.** Flyeralarm's datasheets for the two formats ask for 1 mm bleed. The 85 × 55 files are 87 × 57 mm,
and the 50 × 50 file is 52 × 52 mm. The safety margin is 4 mm from the file edge, so 3 mm inside the cut. The configurator links the datasheet
after you select the format, the material and the colours. Check it again if Flyeralarm changes it.

## Which file goes to which product

Flyeralarm sells fixed formats only. Every file is an _Outdoor-Aufkleber_ on white film, 4/0, in one of two formats.

| Files                                                       | Format               |
| ----------------------------------------------------------- | -------------------- |
| `sticker-72h-{stencil,copyshop}-en-85x55-cmyk.pdf`          | Rectangle 85 × 55 mm |
| `sticker-{nach-der-party,nach-hause}-de-85x55-cmyk.pdf`     | Rectangle 85 × 55 mm |
| `sticker-gesucht-{quiz,party,kino,kunst}-de-85x55-cmyk.pdf` | Rectangle 85 × 55 mm |
| `sticker-wazzup-en-85x55-cmyk.pdf`                          | Rectangle 85 × 55 mm |
| `sticker-mini-raver-50x50-cmyk.pdf`                         | Square 50 × 50 mm    |

Upload the `-cmyk.pdf` file. The `-preview.png` file shows the sticker after the cut and is not a print file.

## Order a test run

Order a small test run first: the 72h sticker in both looks, both football lines, Wazzup, two Gesucht motifs and the mini raver.
The two 72h looks carry their own QR codes, so the scan counts show which look works better.

1. Open [flyeralarm.de](https://www.flyeralarm.com/de/) and go to **Aufkleber**.
2. Select **Outdoor-Aufkleber**, white film, 4/0, and the format from the table above.
3. Select the smallest quantity.
4. Add one cart line for each design.
5. Upload the PDF for each line.
6. Select the data check.
7. Pay.

Flyeralarm product pages need JavaScript. Read the options in a browser, not with `curl`.

## If the data check rejects a file

- **Transparency.** The frame wear of the stamp on the T-shirt is live transparency. Flatten the file to PDF/X-4 and upload it again.
- **Format.** Compare the file against the datasheet of the product. The datasheet link shows after you select the options. A file in the wrong format
  needs a new design, not a new number.

## After the stickers arrive

1. Ask the venue before you put up a sticker. A sticker with permission stays on the wall.
2. Count the scans in the first 14 days. The frontend access log keeps the query string `?s=<code>` for 14 days only.
3. Write the counts per QR code on #481. BRANDING.md § Stickers lists the code of each design.
