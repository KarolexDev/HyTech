"""Writes the rods the lines between poles are drawn with: python tools/hytech/line.py

One straight cable piece in LENGTHS lengths, HyTech_Line_00 upwards, all with the same texture and thickness. The world
code (LineVisuals.java, same numbers there) takes the nearest length and scales it by a few percent. Models of entities
have 64 units per block; the origin is the middle of the rod, which lies along z."""
import json
import os

import numpy as np
from PIL import Image

SHORTEST, RATIO, LENGTHS = 0.18, 1.1, 31  # m
THICK, LONG = 3, 32                       # box size in units; stretched to size
THICKNESS = 0.038                         # m
UNITS = 64

ROOT = os.path.join(os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__)))), 'src', 'main', 'resources')
FOLDER = 'Items/HyTech/Line/'


def write(path, data):
    path = os.path.join(ROOT, path)
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, 'w', encoding='utf-8', newline='\n') as f:
        f.write(json.dumps(data, indent=2) + '\n')


def xyz(x, y, z):
    return {'x': x, 'y': y, 'z': z}


def model(length):
    def face(x, y):
        return {'offset': {'x': x, 'y': y}, 'mirror': {'x': False, 'y': False}, 'angle': 0}
    s = round(THICKNESS * UNITS / THICK, 4)
    layout = {'front': face(36, 0), 'back': face(40, 0), 'left': face(0, 0), 'right': face(0, 4), 'top': face(0, 8), 'bottom': face(4, 8)}
    return {'nodes': [{'id': '1', 'name': 'Line', 'position': xyz(0, 0, 0), 'orientation': {'x': 0, 'y': 0, 'z': 0, 'w': 1},
                       'shape': {'type': 'box', 'offset': xyz(0, 0, 0), 'stretch': xyz(s, s, round(length * UNITS / LONG, 4)),
                                 'settings': {'isPiece': False, 'size': xyz(THICK, THICK, LONG)}, 'textureLayout': layout,
                                 'unwrapMode': 'custom', 'visible': True, 'doubleSided': False, 'shadingMode': 'flat'},
                       'children': []}], 'format': 'prop', 'lod': 'auto'}


def texture():
    """Dark rubber, the same along the whole rod so that no seam shows: lighter above, darker below."""
    im = np.zeros((64, 64, 4), np.uint8)
    im[..., 3] = 255
    im[..., :3] = (38, 39, 43)
    side = np.array([(52, 53, 58), (40, 41, 45), (28, 29, 33)], np.uint8)
    for y in (0, 4):
        im[y:y + 3, 0:32, :3] = side[:, None]
    im[8:40, 0:3, :3] = (55, 56, 61)
    im[8:40, 4:7, :3] = (26, 27, 30)
    return Image.fromarray(im)


def main():
    folder = os.path.join(ROOT, 'Common', FOLDER)
    os.makedirs(folder, exist_ok=True)
    texture().save(os.path.join(folder, 'Line_Texture.png'))
    for i in range(LENGTHS):
        length = SHORTEST * RATIO ** i
        name = f'Line_{i:02d}'
        write(f'Common/{FOLDER}{name}.blockymodel', model(length))
        half = round(length / 2, 3)
        write(f'Server/Models/HyTech/HyTech_{name}.json', {
            'Model': f'{FOLDER}{name}.blockymodel', 'Texture': f'{FOLDER}Line_Texture.png',
            'HitBox': {'Max': {'X': 0.02, 'Y': 0.02, 'Z': half}, 'Min': {'X': -0.02, 'Y': -0.02, 'Z': -half}},
            'MinScale': 0.9, 'MaxScale': 1.1})


if __name__ == '__main__':
    main()
