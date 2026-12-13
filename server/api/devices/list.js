import { listDevices } from '../../lib/devices.js';
import { devicesDeps, handler } from '../../lib/http.js';

export const GET = handler((deps, input, request) => {
  return listDevices(deps, request.headers.get('authorization'));
}, devicesDeps);
