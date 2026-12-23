package Project.Engines;

import Project.Game.RenderFrame;

/** One ray-cast result shared by every CPU engine. */
final class TraceHit {
    double x, y, z, distance;
    int type, side;
    double wallU, wallV;
    double dirX, dirY, dirZ;
    boolean hit, isPlane;
    int[][] map;

    void reset() {
        x = y = z = distance = wallU = wallV = dirX = dirY = dirZ = 0; type = side = 0;
        hit = isPlane = false; map = null;
    }

    /** Grid DDA through one floor map, then the floor and ceiling planes. */
        static TraceHit cast(double ox, double oy, double oz, double rx, double ry, double rz, int[][] startMap, TraceHit result, int maxSteps) {
            result.reset();
            final int mapWidth = startMap[0].length, mapHeight = startMap.length;

            int steps = 0;
            double wallT = Double.POSITIVE_INFINITY;
            int wallType = 0, wallSide = 0;

            segments:
            while (true) {
                double horizontal = Math.sqrt(rx * rx + ry * ry);
                if (horizontal <= 1e-9) break;
                double planeHere = rz < -1e-9 ? -oz / rz : rz > 1e-9 ? (1.0 - oz) / rz : Double.POSITIVE_INFINITY;

                double dx = rx / horizontal, dy = ry / horizontal;
                int mapX = (int) Math.floor(ox), mapY = (int) Math.floor(oy);
                double deltaX = Math.abs(1.0 / dx), deltaY = Math.abs(1.0 / dy);
                double sideX = (dx < 0 ? ox - mapX : mapX + 1.0 - ox) * deltaX;
                double sideY = (dy < 0 ? oy - mapY : mapY + 1.0 - oy) * deltaY;

                while (mapX >= 0 && mapY >= 0 && mapX < mapWidth && mapY < mapHeight) {
                    double horizontalT;
                    int side;
                    if (sideX < sideY) {
                        horizontalT = sideX;
                        sideX += deltaX;
                        mapX += dx < 0 ? -1 : 1;
                        side = 0;
                    }
                    else {
                        horizontalT = sideY;
                        sideY += deltaY;
                        mapY += dy < 0 ? -1 : 1;
                        side = 1;
                    }
                    if (mapX < 0 || mapY < 0 || mapX >= mapWidth || mapY >= mapHeight) break;

                    double candidateT = horizontalT / horizontal;
                    if (candidateT >= planeHere || ++steps > maxSteps) break segments;

                    int type = startMap[mapY][mapX];
                    if (type != 1 && type != 2) continue;

                    double candidateZ = oz + rz * candidateT;
                    if (candidateZ >= 0.0 && candidateZ <= RenderFrame.wallHeightForType(type)) {
                        wallT = candidateT;
                        wallType = type;
                        wallSide = side;
                        break segments;
                    }
                }
                break;
            }

            result.map = startMap;
            result.dirX = rx; result.dirY = ry; result.dirZ = rz;

            double planeT = Double.POSITIVE_INFINITY;
            int planeType = 0;
            if (rz < -1e-9) { planeT = -oz / rz; planeType = -1; }
            else if (rz > 1e-9) { planeT = (1.0 - oz) / rz; planeType = 1; }

            if (wallT < planeT && Double.isFinite(wallT)) {
                double wallHeight = RenderFrame.wallHeightForType(wallType);
                result.hit = true;
                result.distance = wallT;
                result.x = ox + rx * wallT;
                result.y = oy + ry * wallT;
                result.z = Math.clamp(oz + rz * wallT, 0.0, wallHeight);
                result.type = wallType;
                result.side = wallSide;
                result.dirX = rx; result.dirY = ry; result.dirZ = rz;

                double wallU = wallSide == 0 ? result.y : result.x;
                wallU -= Math.floor(wallU);
                if ((wallSide == 0 && rx < 0) || (wallSide == 1 && ry > 0)) wallU = 1.0 - wallU;
                result.wallU = Math.clamp(wallU, 0.0, 0.999999);
                result.wallV = Math.clamp(result.z / wallHeight, 0.0, 0.999999);
            }
            else if (Double.isFinite(planeT) && planeT > 0) {
                result.hit = true;
                result.distance = planeT;
                result.x = ox + rx * planeT;
                result.y = oy + ry * planeT;
                result.z = planeType < 0 ? 0 : 1;
                result.type = planeType;
                result.side = 0;
                result.dirX = rx; result.dirY = ry; result.dirZ = rz;
                result.isPlane = true;
            }
            return result;
        }
}
