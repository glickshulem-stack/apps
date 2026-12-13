# Desk Buddy guide

Standalone Arduino build-guide page for Shulem's "Desk Buddy" project. Not part of the App Vault catalog.
Live address (once merged): https://glickshulem-stack.github.io/apps/desk-buddy/

## The project
Desk buddy robot built only from parts Shulem already has (ELEGOO kits from a school):
- ELEGOO UNO R3 (main board), also an ELEGOO Mega and a Keyestudio UNO
- 2x MAX7219 8x8 LED matrix = the face; LCD 1602 = time/date/temp; DS1307 clock; DHT11 temp; PIR motion wake-up; buzzer
- Wired on a breadboard: UNO 5V/GND go to the breadboard + / - rails, parts take power from the rails
- Robot arm (Mega + SG90 servos + joysticks) is the NEXT project, after the desk buddy

## Page rules (from Shulem)
- One step at a time: add the next step only after he confirms the current one works
- Every action is a checkbox; ticks saved in localStorage (key dbg-ticks-v2)
- Version label top right (currently v0.4); every update comes with a short test checklist
- Desktop: checklist on the left scrolls, wiring diagram + code stay fixed on the right. Phone: diagram first, then checklist
- English only

## Step 1 wiring (current)
Matrix VCC -> + rail, GND -> - rail, DIN -> pin 10, CS -> pin 11, CLK -> pin 12
Code: LedControl lc = LedControl(10, 12, 11, 1);  (library: LedControl by Eberhard Fahle)

## Status
v0.4: Step 1 only (smiley face). Waiting for Shulem to test Step 1. Step 2 = fix orientation + blinking eyes.
